import versioning.BuildConfig

@Suppress("PropertyName")
val minecraft_version: String by project

plugins {
    `maven-publish`
    alias(libs.plugins.fabric.loom.unobfuscated)
    grim.`base-conventions`
    grim.`jij-conventions`
}

repositories {
    if (BuildConfig.mavenLocalOverride) mavenLocal()
    exclusive("https://maven.fabricmc.net/") {
        includeGroup("net.fabricmc")
        includeGroup("net.fabricmc.fabric-api")
    }
    // PE snapshots live here; the aggregator-level include(libs.packetevents.fabric)
    // needs this resolvable even when mavenLocalOverride is off (CI / fresh checkouts).
    exclusive("https://repo.grim.ac/snapshots") {
        includeGroup("ac.grim.grimac")
        includeGroup("com.github.retrooper")
    }
    mavenCentral()
}

// Mojang publishes some LWJGL modules it builds itself only on libraries.minecraft.net, like 26.2's lwjgl-freetype
// 3.4.1-mojang-2.15.0.3. Where Loom provides LWJGL's natives itself, as on ARM, it looks for org.lwjgl on Maven Central
// only, so those versions can't be found. Grim only compiles against these classes and the game brings its own
// libraries at runtime, so LWJGL's own release of the same version is used instead
allprojects {
    configurations.configureEach {
        resolutionStrategy.eachDependency {
            val version = requested.version
            if (requested.group == "org.lwjgl" && version != null && "-mojang" in version) {
                useVersion(version.substringBefore("-mojang"))
                because("Mojang's own LWJGL builds are only on its repository, which Loom doesn't search for LWJGL on ARM")
            }
        }
    }
}

dependencies {
    minecraft("com.mojang:minecraft:$minecraft_version")

    include(project(":fabric:shared"))
    include(project(":fabric:intermediary"))
    include(project(":fabric:official"))
    include(libs.packetevents.fabric)
}

publishing.publications.create<MavenPublication>("maven") {
    artifact(tasks["jar"])
}

tasks {
    jar {
        archiveBaseName = "${rootProject.name}-fabric"
        archiveVersion = rootProject.version as String
    }
}
