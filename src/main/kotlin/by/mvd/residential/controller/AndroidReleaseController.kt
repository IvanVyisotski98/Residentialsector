package by.mvd.residential.controller

import by.mvd.residential.config.CURRENT_USER
import by.mvd.residential.model.entity.User
import jakarta.validation.Valid
import by.mvd.residential.repository.UserRepository
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import jakarta.servlet.http.HttpServletRequest
import org.springframework.core.io.FileSystemResource
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.PreparedStatementCreator
import org.springframework.jdbc.core.RowCallbackHandler
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import org.springframework.web.bind.annotation.*
import org.springframework.web.server.ResponseStatusException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.Path
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import java.util.HexFormat

private const val BLOCK = 512 * 1024
private const val MAX_SIZE = 64L * 1024 * 1024
private const val APK = "application/vnd.android.package-archive"

// Один текущий выпуск. Небольшие блоки ограничивают память драйвера PostgreSQL.
@Entity
@Table(name = "android_release")
class AndroidReleaseRow(@Id val slot: Int,
    @Column(name = "version_code", nullable = false) val code: Int,
    @Column(name = "version_name", nullable = false, length = 32) val name: String,
    @Column(nullable = false) val bytes: Long,
    @Column(nullable = false, length = 64) val digest: String)

@Entity
@Table(name = "android_release_part")
class AndroidReleasePart(@Id val ordinal: Int,
    @Column(nullable = false, length = BLOCK) val payload: ByteArray)

data class AndroidVersion(val code: Int, val name: String, val bytes: Long, val sha256: String) {
    fun statement() = "ResidentialSector/android/v1\ncom.example.residentialsector\n$code\n$name\n$bytes\n$sha256\n"
        .toByteArray(Charsets.US_ASCII)
}

private fun reject(reason: HttpStatus): Nothing = throw ResponseStatusException(reason)

@Service
class AndroidPublisher {
    // Только открытая часть рабочего сертификата. Подпись формируется на машине выпуска.
    private val key = KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(
        Base64.getDecoder().decode("MIIBojANBgkqhkiG9w0BAQEFAAOCAY8AMIIBigKCAYEAyusDjLk4PQw8WzuNVVVNMiAEMtq2lJlRodHCr/SJDESx4obpoQJLwLY372Ne51KOuFRiJNM1G0LIznlX1AyLN2HePqNBp/lY2ID5UNdK3VF3PRAno2pSjD+QAqMmomqmKVgiT1UMfJDP5B/3ihzjkaXoNpD4BKg58Qjt1/lqX/m0YmPlM/dgeaHtDnOd/kcVUxnOU7Ks692yYtx7DSYQJ0H9QwsfWpEpFXPwrSfcg0CTHkxPzjDrCj7nob3XpyzaoyZst0bHOcpNs2KbVYDb1nIgIfpD02/zuihvyDWIi07cXom3mdBjSKVq+Uh4tLT44Zymcf1WaN6E7iMuv8swMEyNohY2/1tAqIabuGIQ2ZDo04LEylw2tG0sZKxhV4SfV3sQEg1TQPKs2q/j6esBr8WZ1J4CxYkAsrIFgYod5Adj9OeuRf6i4cpJY8O0QDlvs8hhOfzeKU91Z3AzhyjX+f81tpD025v3ZremGDvF7gFicxStYaWNy5Ob6NxhAhVXAgMBAAE=")))

    fun verify(version: AndroidVersion, signature: String) {
        if (version.code < 4 || version.name.length > 32 || !version.name.matches(Regex("""\d+(\.\d+){1,3}""")) ||
            version.bytes !in 1..MAX_SIZE || !version.sha256.matches(Regex("[a-f0-9]{64}"))) reject(HttpStatus.BAD_REQUEST)
        if (signature.length != 512 || !runCatching {
            Signature.getInstance("SHA256withRSA").run {
                initVerify(key)
                update(version.statement())
                verify(Base64.getDecoder().decode(signature))
            }
        }.getOrDefault(false)) reject(HttpStatus.FORBIDDEN)
    }
}

@Service
class AndroidPackages(private val db: JdbcTemplate, manager: PlatformTransactionManager) {
    private val transaction = TransactionTemplate(manager)
    private var cached: Pair<AndroidVersion, Path>? = null

    fun current(): AndroidVersion? = db.query(
        "select version_code, version_name, bytes, digest from android_release where slot=1",
        { row, _ -> AndroidVersion(row.getInt(1), row.getString(2), row.getLong(3), row.getString(4)) }
    ).singleOrNull()

    // В сеть и на диск пишем без открытой транзакции. При обрыве остаётся прежняя версия.
    @Synchronized
    fun publish(version: AndroidVersion, input: InputStream) {
        if ((current()?.code ?: 0) >= version.code) reject(HttpStatus.CONFLICT)
        val file = Files.createTempFile("journal-release-", ".part")
        try {
            val hash = MessageDigest.getInstance("SHA-256")
            Files.newOutputStream(file).use { output ->
                val buffer = ByteArray(65536)
                var left = version.bytes
                while (left > 0) {
                    val count = input.read(buffer, 0, minOf(buffer.size.toLong(), left).toInt())
                    if (count < 1) reject(HttpStatus.BAD_REQUEST)
                    hash.update(buffer, 0, count)
                    output.write(buffer, 0, count)
                    left -= count
                }
                if (input.read() != -1 || HexFormat.of().formatHex(hash.digest()) != version.sha256)
                    reject(HttpStatus.BAD_REQUEST)
            }
            transaction.executeWithoutResult {
                val changed = db.update(
                    "update android_release set version_code=?, version_name=?, bytes=?, digest=? where slot=1 and version_code < ?",
                    version.code, version.name, version.bytes, version.sha256, version.code)
                if (changed == 0) {
                    if (current() != null) reject(HttpStatus.CONFLICT)
                    db.update("insert into android_release(slot, version_code, version_name, bytes, digest) values (1,?,?,?,?)",
                        version.code, version.name, version.bytes, version.sha256)
                }
                db.update("delete from android_release_part")
                Files.newInputStream(file).use { stream ->
                    var part = 0
                    while (true) {
                        val bytes = stream.readNBytes(BLOCK)
                        if (bytes.isEmpty()) break
                        db.update("insert into android_release_part(ordinal, payload) values (?,?)", part++, bytes)
                    }
                }
            }
        } finally {
            Files.deleteIfExists(file)
        }
    }

    // Кэшируем проверенный файл вне каталога сайта. Медленный телефон не занимает соединение с БД.
    @Synchronized
    fun download(code: Int): ResponseEntity<FileSystemResource> {
        val version = current()?.takeIf { it.code == code } ?: reject(HttpStatus.NOT_FOUND)
        val file = cached?.takeIf { it.first == version && Files.exists(it.second) }?.second ?: restore(version)
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(APK)).contentLength(version.bytes)
            .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"ResidentialSector-${version.name}.apk\"")
            .body(FileSystemResource(file))
    }

    private fun restore(version: AndroidVersion): Path {
        val file = Files.createTempFile("journal-android-", ".apk")
        try {
            val hash = MessageDigest.getInstance("SHA-256")
            Files.newOutputStream(file).use { out ->
                transaction.executeWithoutResult {
                    db.query(PreparedStatementCreator { connection ->
                        connection.prepareStatement("select payload from android_release_part order by ordinal").apply {
                            fetchSize = 2
                        }
                    }, RowCallbackHandler { row ->
                        val block = row.getBytes(1)
                        hash.update(block)
                        out.write(block)
                    })
                }
            }
            if (Files.size(file) != version.bytes || HexFormat.of().formatHex(hash.digest()) != version.sha256)
                reject(HttpStatus.SERVICE_UNAVAILABLE)
            file.toFile().deleteOnExit()
            cached?.second?.let { runCatching { Files.deleteIfExists(it) } }
            cached = version to file
            return file
        } catch (e: Exception) {
            Files.deleteIfExists(file)
            throw e
        }
    }
}

@RestController
class AndroidReleaseController(private val packages: AndroidPackages, private val publisher: AndroidPublisher,
                               private val users: UserRepository, private val inventory: AndroidInventory) {
    @PostMapping("/api/android/installation", consumes = ["application/json"])
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun report(@RequestAttribute(CURRENT_USER) employee: User, @Valid @RequestBody report: InstallationReport) {
        inventory.report(employee, report)
    }

    // Без входа доступен только номер последнего выпуска с размером и контрольной суммой.
    @GetMapping("/mobile/version")
    fun latest(): ResponseEntity<AndroidVersion> = packages.current()?.let { ResponseEntity.ok(it) }
        ?: ResponseEntity.noContent().build()

    @GetMapping("/api/android/{code}")
    fun mobile(@PathVariable code: Int) = packages.download(code)

    @GetMapping("/web/android")
    fun available(request: HttpServletRequest): ResponseEntity<AndroidVersion> {
        users.webEmployee(request)
        return latest()
    }

    @GetMapping("/web/android/{code}")
    fun web(@PathVariable code: Int, request: HttpServletRequest): ResponseEntity<FileSystemResource> {
        users.webEmployee(request)
        return packages.download(code)
    }

    @PutMapping("/mobile/release", consumes = ["application/octet-stream"])
    fun publish(@RequestHeader("X-Release-Code") code: Int, @RequestHeader("X-Release-Name") name: String,
                @RequestHeader("X-Release-SHA256") sha256: String, @RequestHeader("X-Release-Signature") signature: String,
                request: HttpServletRequest): AndroidVersion {
        val version = AndroidVersion(code, name, request.contentLengthLong, sha256)
        publisher.verify(version, signature)
        packages.publish(version, request.inputStream)
        return version
    }
}
