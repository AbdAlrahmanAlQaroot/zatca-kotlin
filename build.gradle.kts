plugins {
    kotlin("jvm") version "2.2.21"
}

group = "io.github.zatcakotlin"
version = "0.1.0-SNAPSHOT"

repositories {
    mavenCentral()
}

dependencies {
    implementation("org.bouncycastle:bcprov-jdk18on:1.80")
    implementation("org.apache.santuario:xmlsec:4.0.4")
    implementation("org.bouncycastle:bcpkix-jdk18on:1.80")
    testImplementation(kotlin("test"))
    testImplementation(platform("org.junit:junit-bom:5.11.4"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

kotlin {
    jvmToolchain(21)
    explicitApi()
}

tasks.test {
    useJUnitPlatform {
        excludeTags("sandbox")
    }
}

val sandboxTest by tasks.registering(Test::class) {
    group = "verification"
    description = "Runs the opt-in ZATCA developer-portal sandbox integration test (network access)"
    testClassesDirs = sourceSets["test"].output.classesDirs
    classpath = sourceSets["test"].runtimeClasspath
    useJUnitPlatform {
        includeTags("sandbox")
    }
    systemProperty("zatca.sandbox.out", providers.gradleProperty("zatcaSandboxOut").orElse(layout.buildDirectory.dir("sandbox").get().asFile.path).get())
    systemProperty("zatca.sandbox.otp", providers.gradleProperty("zatcaSandboxOtp").orElse("123456").get())
    outputs.upToDateWhen { false }
    testLogging.showStandardStreams = true
}
