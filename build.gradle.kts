plugins {
    kotlin("jvm") version "2.2.21"
    id("com.vanniktech.maven.publish") version "0.37.0"
    id("org.jetbrains.dokka") version "2.3.1"
}

group = "io.github.abdalrahmanalqaroot"
version = "0.2.1"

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

mavenPublishing {
    publishToMavenCentral()
    if (providers.gradleProperty("signingInMemoryKey").isPresent || providers.gradleProperty("signing.gnupg.keyName").isPresent) {
        signAllPublications()
    }
    coordinates("io.github.abdalrahmanalqaroot", project.name, project.version.toString())
    pom {
        name.set(project.name)
        description.set("Unofficial Kotlin/JVM library for ZATCA (Saudi Arabia) Phase 2 e-invoicing: invoice hash, XAdES signing, QR, CSR and a Fatoora API client, plus a Spring Boot starter.")
        url.set("https://abdalrahmanalqaroot.github.io/zatca-kotlin/")
        inceptionYear.set("2026")
        licenses {
            license {
                name.set("The Apache License, Version 2.0")
                url.set("https://www.apache.org/licenses/LICENSE-2.0.txt")
                distribution.set("repo")
            }
        }
        developers {
            developer {
                id.set("AbdAlrahmanAlQaroot")
                name.set("Abd Alrahman Qaroot")
                url.set("https://github.com/AbdAlrahmanAlQaroot")
            }
        }
        scm {
            url.set("https://github.com/AbdAlrahmanAlQaroot/zatca-kotlin")
            connection.set("scm:git:git://github.com/AbdAlrahmanAlQaroot/zatca-kotlin.git")
            developerConnection.set("scm:git:ssh://git@github.com/AbdAlrahmanAlQaroot/zatca-kotlin.git")
        }
    }
}
