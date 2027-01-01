import com.github.gradle.node.npm.task.NpxTask
import org.jmailen.gradle.kotlinter.tasks.LintTask

buildscript {
    dependencies {
        classpath(libs.sqlite.jdbc)
    }
}

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlinter)
    alias(libs.plugins.node.gradle)
    alias(libs.plugins.flyway)
    alias(libs.plugins.jooq.codegen)
    alias(libs.plugins.shadow)
    application
}

group = "uk.co.rafearnold"

val runningInCI: Boolean = System.getenv("CI") == "true"

application.mainClass = "uk.co.rafearnold.calendar.MainKt"

tasks.run<JavaExec> {
    environment("DB_URL", "jdbc:sqlite:calendar.db")
    environment("ASSET_DIRS", "data/assets,src/main/resources/assets")
    environment("HOT_RELOADING", "true")
    environment("ENABLE_AUTH", "false")
    environment("EARLIEST_DATE", "2024-07-15")
    File(".env").readLines().forEach { line ->
        val (key, value) = line.split('=')
        environment(key, value)
    }
}

repositories {
    mavenCentral()
}

dependencies {
    implementation(platform(libs.http4k.bom))
    implementation(libs.http4k.core)
    implementation(libs.http4k.server.jetty)
    implementation(libs.http4k.template.core)

    implementation(libs.pebble)

    implementation(libs.jooq)
    implementation(libs.flyway.core)
    implementation(libs.sqlite.jdbc)

    implementation(libs.google.api.client)

    implementation(libs.jackson.module.kotlin)

    implementation(libs.logback.classic)

    testImplementation(libs.kotlin.test)
    testImplementation(libs.junit.jupiter.params)
    testImplementation(libs.playwright)
    testImplementation(libs.wiremock)
    testRuntimeOnly(libs.jetty.ee10.servlet)
    testImplementation(libs.java.jwt)
    testImplementation(libs.bouncycastle.bcpkix)
}

val dbFile = layout.buildDirectory.file("jooq/schema.db").get().asFile
val dbUrl: String = "jdbc:sqlite:${dbFile.absolutePath}"
val migrations = layout.projectDirectory.dir("src/main/resources/db/migration")

flyway {
    url = dbUrl
}

jooq {
    configuration {
        jdbc {
            url = dbUrl
        }
        generator {
            name = "org.jooq.codegen.KotlinGenerator"
            database {
                excludes = "flyway_schema_history"
            }
            target {
                packageName = "uk.co.rafearnold.calendar.jooq"
            }
        }
    }
}

tasks.flywayMigrate {
    inputs.dir(migrations)
    outputs.file(dbFile)
    outputs.cacheIf { true }
    doFirst {
        dbFile.delete()
        dbFile.parentFile.mkdirs()
    }
}

tasks.jooqCodegen {
    dependsOn("flywayMigrate")
    inputs.dir(migrations)
}

tasks.compileKotlin {
    dependsOn("jooqCodegen")
}

tasks.withType<LintTask> {
    dependsOn("jooqCodegen")
    exclude("/uk/co/rafearnold/calendar/jooq")
}

val installPlaywrightBrowsers = tasks.register<JavaExec>("installPlaywrightBrowsers") {
    description = "Installs the browsers used by the tests"
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass = "com.microsoft.playwright.CLI"
    args = listOf("install", "chromium")
}

tasks.test {
    useJUnitPlatform()
    dependsOn(installPlaywrightBrowsers)
    environment("PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD", "1")
}

kotlin {
    jvmToolchain(21)
}

tasks.check {
    dependsOn("installKotlinterPrePushHook")
}

tasks.processResources {
    dependsOn("buildCss")
}

node {
    if (!runningInCI) {
        val nodeBin = System.getenv("NVM_BIN")
        npmCommand = "$nodeBin/npm"
        npxCommand = "$nodeBin/npx"
    }
}

tasks.register("buildCss", NpxTask::class) {
    description = "Generates the CSS assets required for the frontend"
    command = "@tailwindcss/cli"
    args = listOf(
        "-i", "./src/main/resources/input.css",
        "-o", "./src/main/resources/assets/index.min.css",
        "-m",
    )
    inputs.files(fileTree("./src/main/resources") { include("*.html", "*.css") })
    outputs.file("./src/main/resources/assets/index.min.css")
    dependsOn("npmInstall")
}
