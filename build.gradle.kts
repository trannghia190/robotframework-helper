import io.gitlab.arturbosch.detekt.Detekt
import org.jetbrains.changelog.markdownToHTML
import org.jetbrains.intellij.platform.gradle.TestFrameworkType
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

fun properties(key: String) = project.findProperty(key).toString()

plugins {
    // Java support
    id("java")
    // Kotlin support
    id("org.jetbrains.kotlin.jvm") version "1.8.0"
    // IntelliJ Platform Gradle Plugin 2.x
    // see https://plugins.jetbrains.com/docs/intellij/tools-intellij-platform-gradle-plugin.html
    id("org.jetbrains.intellij.platform") version "2.2.1"
    // gradle-changelog-plugin
    id("org.jetbrains.changelog") version "1.3.1"
    // detekt linter
    id("io.gitlab.arturbosch.detekt") version "1.15.0"
    // ktlint linter
    id("org.jlleitschuh.gradle.ktlint") version "12.1.0"
}

group = properties("pluginGroup")
version = properties("pluginVersion")

// Configure project's dependencies
repositories {
    mavenCentral()
    intellijPlatform {
        defaultRepositories()
    }
}

dependencies {
    detektPlugins("io.gitlab.arturbosch.detekt:detekt-formatting:1.15.0")
    implementation("org.apache.commons:commons-lang3:3.14.0")
    implementation("it.unimi.dsi:fastutil:8.5.13")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.opentest4j:opentest4j:1.3.0")

    intellijPlatform {
        // PyCharm Community 2024.2 (Python plugin is bundled)
        pycharmCommunity("2024.2")
        bundledPlugin("PythonCore")
        // IntelliJ Platform test framework (BasePlatformTestCase, PsiFileFactory, fixtures, ...)
        testFramework(TestFrameworkType.Platform)
    }
}

// Configure IntelliJ Platform Gradle Plugin 2.x
intellijPlatform {
    pluginConfiguration {
        name.set(properties("pluginName"))
        version.set(provider { properties("pluginVersion") })
        ideaVersion {
            sinceBuild.set(properties("pluginSinceBuild"))
            // Explicitly clear the upper bound so the plugin is not capped at the
            // build platform's version (2.x otherwise derives e.g. "242.*").
            untilBuild.set(provider { null })
        }

        // Extract the <!-- Plugin description --> section from README.md
        description.set(provider {
            val lines = file("README.md").readText().lines()
            val start = "<!-- Plugin description -->"
            val end = "<!-- Plugin description end -->"
            if (!lines.containsAll(listOf(start, end))) {
                throw GradleException("Plugin description section not found in README.md:\n$start ... $end")
            }
            markdownToHTML(lines.subList(lines.indexOf(start) + 1, lines.indexOf(end)).joinToString("\n"))
        })

        // Get the latest change notes from the changelog file
        changeNotes.set(provider { changelog.getLatest().toHTML() })
    }
}

// Configure gradle-changelog-plugin plugin.
changelog {
    version.set(properties("pluginVersion"))
    path.set("./CHANGELOG.md")
    itemPrefix.set("-")
    headerParserRegex.set("(\\d\\.\\d+(.\\d+){0,2})".toRegex())
    keepUnreleasedSection.set(true)
    unreleasedTerm.set("[Unreleased]")
    groups.set(listOf("Added", "Changed", "Deprecated", "Removed", "Fixed", "Security"))
}

// Configure detekt plugin.
detekt {
    config = files("./detekt-config.yml")
    buildUponDefaultConfig = true

    reports {
        html.enabled = false
        xml.enabled = false
        txt.enabled = false
    }
}

tasks {
    // IntelliJ Platform 2024.2 requires Java 17
    withType<JavaCompile> {
        sourceCompatibility = "17"
        targetCompatibility = "17"
    }
    withType<KotlinCompile> {
        kotlinOptions.jvmTarget = "17"
    }
    withType<Detekt> {
        jvmTarget = "17"
    }
}
