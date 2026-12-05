package by.mvd.residential.repository

import by.mvd.residential.model.entity.User
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Lock
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.Query
import org.springframework.transaction.annotation.Transactional
import org.springframework.stereotype.Repository

@Repository
interface UserRepository : JpaRepository<User, Long> {
    fun findByLogin(login: String): User?

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from User u where u.id = :id")
    fun lockById(id: Long): User?

    fun findFirst50ByPasswordHashIsNullOrderByIdAsc(): List<User>

    @Transactional
    @Modifying
    @Query("""update User u set u.passwordHash = :hash, u.legacyPassword = ''
              where u.id = :id and u.passwordHash is null and u.legacyPassword = :oldPassword""")
    fun replaceLegacyPassword(id: Long, oldPassword: String, hash: String): Int
}
