@Suppress("PropertyName")
val minecraft_version: String by project
@Suppress("PropertyName")
val fabric_version: String by project

dependencies {
    minecraft("com.mojang:minecraft:$minecraft_version")
    // 26.4 removed SharedSuggestionProvider, so fabric-permissions-api takes a CommandSourceStack here
    compileOnly("me.lucko:fabric-permissions-api:0.7.2")
    compileOnly("net.fabricmc.fabric-api:fabric-api:$fabric_version")
}
