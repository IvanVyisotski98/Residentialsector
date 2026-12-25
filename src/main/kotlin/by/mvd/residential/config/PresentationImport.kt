package by.mvd.residential.config

import by.mvd.residential.controller.ActivityRepository
import by.mvd.residential.controller.CoverageService
import by.mvd.residential.controller.Overview
import by.mvd.residential.model.entity.*
import by.mvd.residential.repository.JournalCategory
import by.mvd.residential.repository.UserRepository
import org.slf4j.LoggerFactory
import org.springframework.boot.context.event.ApplicationReadyEvent
import org.springframework.context.event.EventListener
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionTemplate
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.UUID
import kotlin.math.roundToInt
import kotlin.random.Random

// Разовая подготовка учебного журнала. Участки, планы и доступы не изменяются.
internal object PresentationRecords {
    private val surnames = "Яснопольск Светлогорск Ладомирск Луговск Озёрск Снежинск Лазурск Ветровск Соловьинск Гранитск Сосновск Кленовск Малиновск Березовск Весновск Реченск Залесск Долинск Рябинск Садовск Лесовск Полевск Зоринск Ромашковск".split(' ')
    private val male = "Антон Павел Илья Вадим Матвей Андрей Егор Тимофей Алексей Роман Марк Максим Олег Даниил Виктор Никита Глеб Артём Денис Юрий".split(' ')
    private val female = "Елена Ольга Оксана Алина Наталья Анна Ксения Марина Инна Татьяна Юлия Дарья Ирина Анастасия Валерия Вера Полина Софья Светлана Надежда".split(' ')
    private val fathers = "Серге Александр Павл Петр Виктор Иван Андре Олег Максим Михайл Роман Дмитри".split(' ')
        .map { if (it in listOf("Серге","Андре","Дмитри")) it + "ев" else it + "ов" }
    private val streets = listOf("Акварельная","Солнечных часов","Янтарного ручья","Луговых трав","Кленового сада","Тихих озёр","Ивовая аллея","Сиреневой рощи")
    private val work = listOf("Мастерская «Акварель»","Центр «Летний сад»","Ателье «Лён»","Студия «Парус»","Фабрика «Листопад»","Бюро «Северное окно»","Пекарня «Василёк»")
    private val format = DateTimeFormatter.ofPattern("dd.MM.uuuu")

    fun rows(user: User, section: Int, today: LocalDate): List<SectorLog> {
        val plan = user.totalAssigned ?: 0
        val ratio = listOf(0.82,0.56,0.71,0.43,0.94)[section % 5]
        val people = if (plan > 0) (plan * ratio).roundToInt().coerceIn(1, 960 - section % 5 * 90)
            else listOf(72,46,87,53,64)[section % 5]
        val homes = people - people / 4
        val vacant = (homes / 7).coerceIn(3,34) + section % 3
        val abandoned = (homes / 10).coerceIn(2,25) + section % 2
        val city = when (user.accessDistrict?.removeSuffix(" район")) {
            "Круглянский" -> "Круглое"
            "Могилёвский" -> "Могилёв"
            else -> if (user.accessRegion == "г. Минск") "Минск" else "пос. Светлолесье"
        } + " (демо)"
        val region = user.accessRegion?.ifBlank { null } ?: "Учебный участок"
        val rng = Random(31 + section)
        val rows = mutableListOf<SectorLog>()
        var resident = 0
        for (i in 0 until homes + vacant + abandoned) {
            val status = when {
                i < homes -> PremisesStatus.RESIDENTIAL
                i < homes + vacant -> PremisesStatus.VACANT
                else -> PremisesStatus.ABANDONED
            }
            val occupied = status == PremisesStatus.RESIDENTIAL
            val marked = occupied && (i == minOf(1, homes - 1) || i % 17 == 15)
            val pair = i < people - homes
            val flat = if (occupied && i % 3 == 0) (1 + (i*7+section*3)%48).toString() else null
            val visit = today.minusDays(when(i) {
                0, homes, homes + vacant -> 0L
                1 -> 1L
                else -> rng.nextLong(2, 36)
            })
            val base = SectorLog(userId=user.id, ownerId=user.id,
                region=region, city=city, street=streets[i % streets.size],
                house=(1 + i / streets.size).toString() + (if (section == 0) "" else "/" + (section + 1)), apartment=flat,
                date=visit.format(format), premisesStatus=status, isWatchListed=marked)
            if (!occupied) {
                val note = if (status == PremisesStatus.VACANT) "Помещение пустует. Проживающих нет."
                    else "Дом заброшен. Проживающих нет."
                rows.add(base.copy(clientRequestId=UUID.randomUUID(),notes="Учебный пример. " + note))
                continue
            }
            val family = if (i == 0) surnames.first() else surnames[(i + section * 7) % (surnames.size - 1) + 1]
            repeat(if (pair) 2 else 1) { member ->
                val n = resident++
                val woman = if (member == 1) true else if (pair || i == 0) false else rng.nextBoolean()
                val first = if (n == 0) male[section % male.size] else (if (woman) female else male).random(rng)
                val father = if (n == 0) fathers.first() else fathers.random(rng)
                val name = family + (if (woman) "ая " else "ий ") + first + " " + father + (if (woman) "на" else "ич")
                val weapon = i == 0 && member == 0 || !marked && i % 7 == 4 && member == 0
                val note = when {
                    marked -> "Помещение состоит на учёте как притон."
                    weapon -> "Владелец охотничьего оружия."
                    else -> listOf("Сведения о проживании уточнены.","Проведена беседа при обходе.","Сведения о жильцах актуальны.").random(rng)
                }
                val dob = LocalDate.of(1960,1,1).plusDays(((n * 1511L + section * 941L + 9341L) % 16001))
                rows.add(base.copy(clientRequestId=UUID.randomUUID(),fullName=name,
                    sex=if (woman) CitizenSex.FEMALE else CitizenSex.MALE, birthDate=dob.format(format),
                    hasWeapon=weapon, phone="+375 (00) 000-" + "%02d-%02d".format((section * 10 + n / 100) % 100, n % 100),
                    workPlace=if (dob.year < 1964) "На пенсии" else work.random(rng),
                    residentsInfo=if (pair) "Совместно проживает ещё один взрослый" else "Проживает самостоятельно",
                    notes="Учебный пример. " + note))
            }
        }
        check(resident == people)
        return rows
    }
}

@Component
class PresentationImport(
    private val tx: TransactionTemplate,
    private val users: UserRepository,
    private val events: ActivityRepository,
    private val jdbc: JdbcTemplate,
    private val coverage: CoverageService
) {
    private val logger = LoggerFactory.getLogger(javaClass)
    private val batch = "Учебный импорт 25.12.26"

    @EventListener(ApplicationReadyEvent::class)
    fun start() {
        val requested = System.getenv("JOURNAL_PRESENTATION_ONCE") ?: return
        if (requested == "off") return
        val commit = System.getenv("RENDER_GIT_COMMIT")
        if (commit.isNullOrBlank() || requested.substringBefore(':') != commit ||
            (requested.substringAfter(':').toLongOrNull() ?: 0L) - Instant.now().epochSecond !in 1L..1800L ||
            System.getenv("RENDER_EXTERNAL_HOSTNAME") != "residentialsector.onrender.com") {
            logger.info("VIDEO_SAMPLE ignored outside approved release")
            return
        }
        try {
            check(jdbc.dataSource!!.connection.use { it.metaData.databaseProductName == "PostgreSQL" })
            val result = replace()
            logger.info("VIDEO_SAMPLE committed {}", result)
        } catch (e: Exception) {
            // Отчёт не содержит исходных полей, логинов или SQL с данными.
            logger.error("VIDEO_SAMPLE rolled back {} {}", e.javaClass.simpleName,
                generateSequence<Throwable>(e) { it.cause }.last().javaClass.simpleName)
        }
    }

    private fun number(sql: String) = requireNotNull(jdbc.queryForObject(sql, Long::class.java))

    internal fun replace(): String = checkNotNull(tx.execute {
        if (jdbc.execute(org.springframework.jdbc.core.ConnectionCallback { c -> c.metaData.databaseProductName }) == "PostgreSQL") {
            jdbc.execute("set local lock_timeout = '4s'")
            jdbc.execute("lock table users, sector_logs in share row exclusive mode")
        }
        if (jdbc.queryForObject("select count(*) from journal_activity where channel = ?", Long::class.java, batch) != 0L)
            return@execute "already applied"
        val staff = users.findAll().sortedBy { it.id }
        val sections = staff.filter { it.accessRole == AccessRole.OFFICER && !it.blocked }
            .sortedBy { it.accessDistrict.isNullOrBlank() }
        val before = number("select count(*) from sector_logs")
        check(sections.isNotEmpty() && before <= 10000 && sections.size <= 50)
        val today = LocalDate.now(ZoneId.of("Europe/Minsk"))
        val sample = sections.mapIndexed { i,user -> PresentationRecords.rows(user,i,today) }.flatten()
        check(sample.isNotEmpty() && sample.size <= 15000)
        // Нулевой идентификатор означает системный импорт. Действия не приписываются сотрудникам.
        val acknowledged = jdbc.update("""
            insert into record_removals(record_id,owner_id,admin_id,request_id,removed_at,citizen_only)
            select id,owner_id,0,owner_request_id,current_timestamp,false from sector_logs where owner_id is not null
        """.trimIndent())
        check(jdbc.update("delete from sector_logs").toLong() == before)
        val insert = """insert into sector_logs
            (owner_id,user_id,owner_request_id,region,city,street,house,apartment,date,visit_date,
             premises_status,is_watch_listed,full_name,birth_date,sex,phone,work_place,has_weapon,residents_info,notes)
            values (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)"""
        jdbc.batchUpdate(insert, sample, 250) { ps, r ->
            arrayOf<Any?>(r.ownerId,r.userId,r.clientRequestId,r.region,r.city,r.street,r.house,r.apartment,
                r.date,java.sql.Date.valueOf(by.mvd.residential.model.parseVisitDate(r.date)!!),
                r.premisesStatus!!.name,r.isWatchListed,r.fullName,r.birthDate,r.sex?.name,r.phone,r.workPlace,
                r.hasWeapon,r.residentsInfo,r.notes).forEachIndexed { index, field -> ps.setObject(index + 1, field) }
        }
        check(number("select count(*) from sector_logs") == sample.size.toLong())
        check(number("select count(distinct owner_id) from sector_logs") == sections.size.toLong())
        val viewers = staff.filter { it.accessRole.supervisor && !it.blocked }.distinctBy {
            Triple(it.accessRole, it.accessRegion, it.accessDistrict)
        }
        val reports = (viewers + sections).take(16).map { viewer ->
            val summary = coverage.forViewer(viewer)
            val matching = sections.filter { user ->
                when(viewer.accessRole) {
                    AccessRole.MINISTRY -> true
                    AccessRole.REGION -> user.accessRegion == viewer.accessRegion
                    AccessRole.DISTRICT_HEAD -> user.accessRegion == viewer.accessRegion && user.accessDistrict == viewer.accessDistrict
                    else -> user.id == viewer.id
                }
            }.map { it.id }.toSet()
            val expected = sample.filter { it.ownerId in matching }
            check(summary.counts[JournalCategory.ALL] == expected.size.toLong())
            check(summary.coverage.residents == expected.count { it.fullName.isNotBlank() }.toLong())
            if (expected.isNotEmpty()) check(summary.counts.values.all { it > 0 } && summary.vacant > 0)
            viewer.accessRole.name + "=" + describe(summary)
        }
        fun record(operation: Operation, count: Int) = events.save(Activity(actorId=0L,actor="Система",
            operation=operation,channel=batch,amount=count,description="Подготовка вымышленных примеров для видеозаписи"))
        if (before > 0) record(Operation.REMOVE, before.toInt())
        record(Operation.ENTRY, sample.size)
        "old=$before receipts=$acknowledged new=${sample.size} sections=${sections.size} " + reports.joinToString(" ")
    })

    private fun describe(summary: Overview): String {
        val c = summary.coverage
        return "${c.percent}% plan=${c.assigned} covered=${c.covered} vacant=${summary.vacant} " +
            summary.counts.entries.joinToString(",") { "${it.key}:${it.value}" }
    }
}
