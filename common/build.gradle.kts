plugins {
    `maven-publish`
    grim.`base-conventions`
}

repositories {
    // Grim API & PacketEvents
    grimPublicArtifacts()

    // ViaVersion
    exclusive("https://repo.viaversion.com", { mavenContent { releasesOnly() } }) {
        includeGroup("com.viaversion")
    }

    // Configuralize
    exclusive("https://nexus.scarsz.me/content/repositories/releases", { mavenContent { releasesOnly() } }) {
        includeGroup("github.scarsz")
    }

    // Cumulus
    exclusive("https://repo.opencollab.dev/maven-releases/", { mavenContent { releasesOnly() } }) {
        includeGroup("org.geysermc.api")
    }

    // Floodgate
    exclusive("https://repo.opencollab.dev/maven-snapshots/", { mavenContent { snapshotsOnly() } }) {
        includeGroup("org.geysermc.floodgate")
        includeGroup("org.geysermc.cumulus")
        includeModule("org.geysermc", "common")
        includeModule("org.geysermc", "geyser-parent")
    }

    mavenCentral()
}


val blockGeometry = configurations.create("blockGeometry") {
    isCanBeConsumed = false
    isTransitive = false
}

tasks.processResources {
    from(zipTree(blockGeometry.elements.map { it.single().asFile })) {
        include("block-geometry/vanilla-shapes-java.bgeo", "block-geometry/provenance.json")
    }
}

dependencies {
    blockGeometry(libs.block.geometry)
    // compileOnly, not api: each platform bundles PE via its own JiJ/shade path,
    // so api() here would nest packetevents-api a second time (~4.2MB) in the jars.
    compileOnly(libs.packetevents.api)
    api(libs.cloud.core)
    api(libs.cloud.processors.requirements)
    api(libs.configuralize) {
        artifact {
            classifier = "slim"
        }
        exclude(group = "org.yaml", module = "snakeyaml")
    }
    // Bump snakeyaml (transitive dep of configuralize) 1.29 -> 2.2+ for geyser-fabric
    api(libs.snakeyaml)
    api(libs.fastutil)
    api(libs.adventure.text.minimessage)
    compileOnly(libs.jetbrains.annotations)
    api(libs.hikaricp)
    runtimeOnly(libs.slf4j.jdk14)
    api(libs.grim.api)
    api(libs.grim.internal)
    compileOnly(libs.grim.internal.shims)
    compileOnly(libs.mongoDriverSync)

    compileOnly(libs.geyser.base.api) {
        isTransitive = false // messes with guava otherwise
    }

    // The self-contained API jar retains DeviceOs; its unshaded POM references a retired Geyser snapshot.
    compileOnly(variantOf(libs.floodgate.api) { classifier("shaded") }) { isTransitive = false }
    compileOnly(libs.viaversion)
    compileOnly(libs.viabackwards)
    compileOnly(libs.netty)
    compileOnly(libs.luckperms)

    testImplementation("org.junit.jupiter:junit-jupiter:5.11.4")
    testImplementation("org.xerial:sqlite-jdbc:3.46.1.3")
    testImplementation("org.mockito:mockito-core:5.14.2")
    testImplementation(libs.packetevents.api)
    testRuntimeOnly(libs.viaversion)
    testRuntimeOnly(libs.netty)
    testRuntimeOnly(libs.grim.internal.shims)
    testRuntimeOnly("com.google.guava:guava:31.0.1-jre")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")

    // PacketEvents reads its item-component registry when the mining tests equip a tool.
    testImplementation(libs.packetevents.netty.common)
    testRuntimeOnly("net.kyori:adventure-nbt:${libs.versions.adventure.asProvider().get()}")
    testRuntimeOnly("net.kyori:adventure-text-serializer-gson:${libs.versions.adventure.asProvider().get()}")
}

// CompensatedWorld and PacketEvents bind their block palettes to the first server in a JVM.
val geometryFixture = "ac/grim/grimac/utils/collisions/BlockGeometryTest.class"
val blockGeometryTest = tasks.register<Test>("blockGeometryTest") {
    group = "verification"
    description = "Tests Java block geometry with an isolated PacketEvents server palette."
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    useJUnitPlatform()
    include(geometryFixture)
    systemProperty("GrimPlatformOverride", "bukkit")
}

tasks.test {
    dependsOn(blockGeometryTest)
    exclude(geometryFixture)
    useJUnitPlatform()
    // The live-write regression resolves Grim's version without a server loader.
    systemProperty("GrimPlatformOverride", "bukkit")
}

publishing.publications.create<MavenPublication>("maven") {
    from(components["java"])
}
