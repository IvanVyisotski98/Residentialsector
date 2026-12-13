package by.mvd.residential.config

import by.mvd.residential.model.parseVisitDate
import org.springframework.boot.CommandLineRunner
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Component

@Component
class JournalVisitDateBackfill(private val jdbc: JdbcTemplate) : CommandLineRunner {
    override fun run(vararg args: String) {
        var after = 0L
        while (true) {
            val batch = jdbc.query(
                """select id, date from sector_logs where id > ? and visit_date is null
                    and date is not null and trim(date) <> '' order by id limit 250""",
                { row, _ -> row.getLong("id") to row.getString("date") }, after
            )
            if (batch.isEmpty()) return
            val updates = batch.mapNotNull { (id, raw) -> parseVisitDate(raw)?.let { arrayOf<Any>(it, id, raw) } }
            if (updates.isNotEmpty()) {
                jdbc.batchUpdate("update sector_logs set visit_date = ? where id = ? and date = ? and visit_date is null", updates)
            }
            after = batch.last().first
        }
    }
}
