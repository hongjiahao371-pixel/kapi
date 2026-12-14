plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.serialization")
}
java { sourceCompatibility=JavaVersion.VERSION_17; targetCompatibility=JavaVersion.VERSION_17 }
kotlin { compilerOptions {jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)} }
dependencies {
    implementation(project(":core"))
    implementation("org.apache.pdfbox:pdfbox:3.0.8")
    testImplementation(libs.junit)
}
tasks.withType<Test>().configureEach {
    useJUnit()
    systemProperty("bankPdfFixture",providers.gradleProperty("bankPdfFixture").orElse("").get())
}
tasks.register<Jar>("nasImportJar") {
    dependsOn(tasks.named("classes"))
    destinationDirectory.set(project(":core").layout.buildDirectory.dir("libs"))
    archiveFileName.set("guizhang-import.jar")
    duplicatesStrategy=DuplicatesStrategy.EXCLUDE
    manifest {attributes["Main-Class"]="kapi.nasimport.Main"}
    from(sourceSets.main.get().output)
    from(configurations.runtimeClasspath.get().map {if(it.isDirectory) it else zipTree(it)})
    exclude("META-INF/*.SF","META-INF/*.RSA","META-INF/*.DSA","module-info.class","META-INF/versions/**")
}
