plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

rootProject.name = "zatca-kotlin"

include("zatca-kotlin-spring-boot-starter")
include("zatca-kotlin-mcp")
