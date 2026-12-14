package by.mvd.residential.dto

import by.mvd.residential.model.entity.User
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.Size

data class ProfileDto(
    @field:Size(max = 255)
    val fullName: String = "",

    @field:Size(max = 255)
    val rank: String = "",

    @field:Size(max = 255)
    val position: String = "",

    @field:Size(max = 255)
    val department: String = "",

    @field:Min(0)
    @field:Max(1_000_000)
    val totalAssigned: Int = 0,
    @field:Min(0) @field:Max(1_000_000)
    val previousAssigned: Int? = null
)

fun User.toProfileDto() = ProfileDto(
    fullName = fullName,
    rank = rank.orEmpty(),
    position = position.orEmpty(),
    department = department.orEmpty(),
    totalAssigned = totalAssigned ?: 0
)
