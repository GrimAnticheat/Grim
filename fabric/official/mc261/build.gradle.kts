@Suppress("PropertyName")
val minecraft_version: String by project
@Suppress("PropertyName")
val fabric_version: String by project

dependencies {
    minecraft("com.mojang:minecraft:$minecraft_version")
    // Up to 26.3 fabric-permissions-api takes a SharedSuggestionProvider, which 26.4 removed
    compileOnly("me.lucko:fabric-permissions-api:0.7.0")
    compileOnly("net.fabricmc.fabric-api:fabric-api:$fabric_version")
}
