plugins {
    kotlin("jvm")
    application
}

group = "io.github.abdalrahmanalqaroot"
version = rootProject.version

repositories {
    mavenCentral()
}

val mcpSdkVersion = "0.14.0"
val ktorVersion = "3.4.3"

dependencies {
    implementation(project(":"))
    implementation("org.bouncycastle:bcprov-jdk18on:1.80")
    implementation("org.bouncycastle:bcpkix-jdk18on:1.80")
    implementation("io.modelcontextprotocol:kotlin-sdk-server:$mcpSdkVersion")
    implementation("io.ktor:ktor-server-cio:$ktorVersion")
    runtimeOnly("org.slf4j:slf4j-simple:2.0.17")
    testImplementation(kotlin("test"))
    testImplementation(platform("org.junit:junit-bom:5.11.4"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    testImplementation("io.modelcontextprotocol:kotlin-sdk-client:$mcpSdkVersion")
    testImplementation("io.ktor:ktor-server-test-host:$ktorVersion")
    testImplementation("io.ktor:ktor-client-cio:$ktorVersion")
}

kotlin {
    jvmToolchain(21)
}

application {
    mainClass.set("io.github.zatcakotlin.mcp.MainKt")
    applicationName = "zatca-kotlin-mcp"
}

tasks.test {
    useJUnitPlatform {
        excludeTags("sandbox")
    }
    dependsOn(tasks.installDist)
    systemProperty("zatca.mcp.dist", layout.buildDirectory.dir("install/zatca-kotlin-mcp").get().asFile.path)
}

val sandboxTest by tasks.registering(Test::class) {
    group = "verification"
    description = "Runs the opt-in ZATCA developer-portal sandbox test through the REST API (network access)"
    testClassesDirs = sourceSets["test"].output.classesDirs
    classpath = sourceSets["test"].runtimeClasspath
    useJUnitPlatform {
        includeTags("sandbox")
    }
    systemProperty("zatca.sandbox.otp", providers.gradleProperty("zatcaSandboxOtp").orElse("123456").get())
    outputs.upToDateWhen { false }
    testLogging.showStandardStreams = true
}
