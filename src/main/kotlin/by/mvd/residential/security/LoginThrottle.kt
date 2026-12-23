package by.mvd.residential.security

import java.util.concurrent.TimeUnit
import org.springframework.stereotype.Component

class LoginPaused(val retryAfterSeconds: Long) : RuntimeException()

// Один экземпляр на сервер. Обе точки входа используют одни и те же счётчики.
// Под блокировкой только учёт попыток, без запросов к БД и проверки пароля.
@Component
class LoginThrottle(private val now: () -> Long = System::nanoTime) {
    private val window = TimeUnit.MINUTES.toNanos(1)
    private val attempts = LinkedHashMap<String, ArrayDeque<Long>>()

    fun <T : Any> check(login: String, onLimit: () -> Unit = {}, verify: () -> T?): T? {
        val batch = synchronized(attempts) {
            val time = now()
            // Порядок по последней принятой попытке. Удаляем устаревшие ключи.
            while (attempts.isNotEmpty()) {
                val oldest = attempts.entries.first()
                if (time - oldest.value.last() < window) break
                attempts.remove(oldest.key)
            }
            val queue = attempts[login] ?: ArrayDeque()
            while (queue.isNotEmpty() && time - queue.first() >= window) queue.removeFirst()
            if (queue.size >= 8) {
                val remaining = window - (time - queue.first())
                throw LoginPaused(TimeUnit.NANOSECONDS.toSeconds(remaining - 1) + 1)
            }
            // Резервируем место до начала проверки, включая параллельные запросы.
            queue.addLast(time)
            attempts.remove(login)
            if (attempts.size >= 4096) attempts.remove(attempts.keys.first())
            attempts[login] = queue
            queue
        }
        val result = verify()
        if (result == null && synchronized(attempts) { attempts[login] === batch && batch.size >= 8 }) onLimit()
        if (result != null) synchronized(attempts) {
            if (attempts[login] === batch) attempts.remove(login)
        }
        return result
    }
}
