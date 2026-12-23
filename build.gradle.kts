import java.security.MessageDigest
import java.util.HexFormat

plugins {
    kotlin("jvm") version "2.3.21"
    kotlin("plugin.spring") version "2.3.21"
    id("org.springframework.boot") version "4.1.0"
    id("io.spring.dependency-management") version "1.1.7"
    kotlin("plugin.jpa") version "2.3.21"
}

group = "by.mvd"
version = "0.0.1-SNAPSHOT"
description = "residential-sector-api"

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(17))
           }
}

repositories {
    mavenCentral()
}

dependencies {
    implementation("org.apache.poi:poi-ooxml:5.5.1")
    implementation("com.google.zxing:core:3.5.3")
    implementation("dev.samstevens.totp:totp:1.7.1") { isTransitive = false }
    implementation("commons-codec:commons-codec:1.20.0")
    implementation("org.springframework.boot:spring-boot-starter-data-jpa")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.jetbrains.kotlin:kotlin-reflect")
    implementation("tools.jackson.module:jackson-module-kotlin")
    runtimeOnly("com.h2database:h2")
    testImplementation("org.springframework.boot:spring-boot-starter-data-jpa-test")
    testImplementation("org.springframework.boot:spring-boot-starter-validation-test")
    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("org.jetbrains.kotlin:kotlin-test-junit5")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    runtimeOnly("org.postgresql:postgresql")
}

kotlin {
    compilerOptions {
        freeCompilerArgs.addAll("-Xjsr305=strict", "-Xannotation-default-target=param-property")
    }
}

allOpen {
    annotation("jakarta.persistence.Entity")
    annotation("jakarta.persistence.MappedSuperclass")
    annotation("jakarta.persistence.Embeddable")
}

tasks.withType<Test> {
    useJUnitPlatform()
}

// Идентификатор одинаков на всех экземплярах одной версии сайта.
// Время сборки и параметры конкретного сервера в него не входят.
val journalRoot = file("src/main/resources/static")
val journalDigest = MessageDigest.getInstance("SHA-256")
journalRoot.walkTopDown().filter { it.isFile }
    .sortedBy { it.relativeTo(journalRoot).invariantSeparatorsPath }
    .forEach { resource ->
        journalDigest.update(resource.relativeTo(journalRoot).invariantSeparatorsPath.toByteArray())
        journalDigest.update(0.toByte())
        journalDigest.update(MessageDigest.getInstance("SHA-256").digest(resource.readBytes()))
    }
val journalVersion = HexFormat.of().formatHex(journalDigest.digest())

tasks.processResources {
    inputs.property("journalVersion", journalVersion)
    filteringCharset = "UTF-8"
    filesMatching(listOf("static/index.html", "static/journal/update.js", "static/journal/version.txt")) {
        filter { line: String -> line.replace("@JOURNAL_VERSION@", journalVersion) }
    }
}
