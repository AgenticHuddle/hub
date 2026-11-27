import org.jetbrains.kotlin.gradle.dsl.kotlinExtension

plugins {
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.detekt) apply false
    alias(libs.plugins.kover)
}

group = "dev.agentichuddle"
version = "0.2.0"

dependencies {
    kover(project(":server"))
    kover(project(":detekt-rules"))
}

kover {
    reports {
        filters {
            excludes {
                // `main()` only reads the environment and starts the server; everything it wires is tested.
                classes("dev.agentichuddle.hub.MainKt")
            }
        }
        verify {
            rule {
                minBound(80)
            }
        }
    }
}

subprojects {
    group = rootProject.group
    version = rootProject.version

    apply(plugin = "dev.detekt")
    apply(plugin = "org.jetbrains.kotlinx.kover")

    plugins.withId("org.jetbrains.kotlin.jvm") {
        kotlinExtension.jvmToolchain(25)

        dependencies {
            add("testImplementation", platform(rootProject.libs.junit.bom))
            add("testImplementation", rootProject.libs.kotlin.test)
            add("testImplementation", rootProject.libs.junit.jupiter)
            add("testRuntimeOnly", rootProject.libs.junit.platform.launcher)
        }

        tasks.withType<Test>().configureEach {
            useJUnitPlatform()
        }
    }

    extensions.configure<dev.detekt.gradle.extensions.DetektExtension> {
        buildUponDefaultConfig.set(true)
        config.setFrom(rootProject.file("config/detekt/detekt.yml"))
    }

    dependencies {
        add("detektPlugins", project(":detekt-rules"))
    }
}

tasks.register("verifyAll") {
    group = "verification"
    description = "Static analysis, tests and the 80% coverage gate."
    dependsOn(subprojects.map { "${it.path}:check" }, "koverVerify")
}
