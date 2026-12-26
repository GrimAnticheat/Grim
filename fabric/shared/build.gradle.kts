// Shared Fabric platform code for the intermediary + official variants (no NMS).
// Named "shared" (not "common") so its Gradle capability and nested-jar filename do not
// collide with the top-level cross-platform :common module.

plugins {
    `java-library`
    grim.`base-conventions`
}

repositories {
    exclusive("https://maven.fabricmc.net/") {
        includeGroup("net.fabricmc")
        includeGroup("net.fabricmc.fabric-api")
    }
    grimPublicArtifacts()
    exclusive("https://jitpack.io", { mavenContent { releasesOnly() } }) {
        includeGroup("com.github.Fallen-Breath.conditional-mixin")
    }
    exclusive("https://nexus.scarsz.me/content/repositories/releases", { mavenContent { releasesOnly() } }) {
        includeGroup("github.scarsz")
    }
    exclusive("https://libraries.minecraft.net", { mavenContent { releasesOnly() } }) {
        includeModule("com.mojang", "brigadier")
    }
    mavenCentral()
}

dependencies {
    compileOnly(project(":common"))
    compileOnly(libs.grim.api)
    compileOnly(libs.grim.internal)
    compileOnly(libs.grim.internal.shims)

    compileOnly(libs.netty)
    compileOnly(libs.packetevents.api)

    compileOnly(libs.fabric.loader)

    compileOnly(libs.cloud.fabric)
    // javac 22+ reads the type annotations in cloud's class files and fails on Brigadier types it can't resolve
    compileOnly("com.mojang:brigadier:1.0.18")
    compileOnly(libs.luckperms)

    compileOnly("org.yaml:snakeyaml:2.2")
    compileOnly("org.slf4j:slf4j-api:2.0.17")
    compileOnly("org.apache.logging.log4j:log4j-api:2.24.3")
    compileOnly(libs.jetbrains.annotations)
}
