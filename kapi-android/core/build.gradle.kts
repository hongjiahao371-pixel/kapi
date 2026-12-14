plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.serialization")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    api(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.core)
    // BIFF .xls exports used by older bookkeeping apps; values only, never execute formulas.
    implementation("net.sourceforge.jexcelapi:jxl:2.6.12")
    implementation("org.apache.commons:commons-compress:1.28.0")

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}

sourceSets.named("test") {resources.srcDir(rootProject.projectDir.parentFile.resolve("shared/recognition"))}

tasks.withType<Test>().configureEach {
    useJUnit()
    testLogging {
        events("passed", "skipped", "failed")
        showStandardStreams = true
    }
}

// Headless NAS import worker reuses this module rather than duplicating financial parsing in Go.
tasks.register("nasImportJar") {
    dependsOn(":nas-import:nasImportJar")
}
