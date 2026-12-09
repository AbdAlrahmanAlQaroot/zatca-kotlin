plugins {
    kotlin("jvm")
    id("com.vanniktech.maven.publish")
    id("org.jetbrains.dokka")
}

group = "io.github.abdalrahmanalqaroot"
version = rootProject.version

repositories {
    mavenCentral()
}

dependencies {
    api(project(":"))
    implementation(platform("org.springframework.boot:spring-boot-dependencies:4.2.0"))
    implementation("org.springframework.boot:spring-boot-autoconfigure")
    implementation("org.bouncycastle:bcprov-jdk18on:1.80")
    implementation("org.bouncycastle:bcpkix-jdk18on:1.80")
    testImplementation(platform("org.springframework.boot:spring-boot-dependencies:4.2.0"))
    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation(kotlin("test"))
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

kotlin {
    jvmToolchain(21)
    explicitApi()
}

tasks.test {
    useJUnitPlatform()
}

configurations.all {
    resolutionStrategy.eachDependency {
        if (requested.group == "org.jetbrains.kotlin" &&
            (requested.name.startsWith("kotlin-stdlib") || requested.name.startsWith("kotlin-test") || requested.name == "kotlin-reflect")) {
            useVersion("2.2.21")
        }
    }
}

mavenPublishing {
    publishToMavenCentral()
    if (providers.gradleProperty("signingInMemoryKey").isPresent || providers.gradleProperty("signing.gnupg.keyName").isPresent) {
        signAllPublications()
    }
    coordinates("io.github.abdalrahmanalqaroot", project.name, project.version.toString())
    pom {
        name.set(project.name)
        description.set("Spring Boot starter that auto-configures the zatca-kotlin Fatoora API client.")
        url.set("https://github.com/AbdAlrahmanAlQaroot/zatca-kotlin")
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
