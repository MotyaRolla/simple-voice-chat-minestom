plugins {
    `java-library`
    `maven-publish`
}

group = "dev.lu15"
version = "0.3.0-26.4-SNAPSHOT"

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(25))
    }
}

repositories {
    mavenCentral()
}

dependencies {
    // minestom 26.4
    val minestom = "net.minestom:minestom:2026.12.08a-26.4"
    compileOnly(minestom)
    testImplementation(minestom)
    testImplementation("net.minestom:testing:2026.12.08a-26.4")

    // logging
    implementation("org.slf4j:slf4j-api:2.0.17")

    // testing
    testImplementation(platform("org.junit:junit-bom:5.13.4"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    testImplementation("ch.qos.logback:logback-classic:1.5.18")
}

tasks.test {
    useJUnitPlatform()
    systemProperty("minestom.inside-test", "true")
}

publishing {
    publications {
        create<MavenPublication>("mavenJava") {
            from(components["java"])
        }
    }
}
