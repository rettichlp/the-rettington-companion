import org.gradle.api.JavaVersion.VERSION_25

plugins {
    id("net.fabricmc.fabric-loom")
    id("me.modmuss50.mod-publish-plugin") version "2.2.1"
    `maven-publish`
}

val minecraftVersion = sc.current.version

version = "${property("mod_version")}+$minecraftVersion"
group = property("maven_group") as String

base {
    archivesName = rootProject.name
}

repositories {
    // Add repositories to retrieve artifacts from in here.
    // You should only use this when depending on other mods because
    // Loom adds the essential maven repositories to download Minecraft and libraries from automatically.
    // See https://docs.gradle.org/current/userguide/declaring_repositories.html
    // for more information about repositories.
    mavenCentral()

    maven {
        name = "Terraformers"
        url = uri("https://maven.terraformersmc.com/")
    }

    maven {
        name = "Xaero's Maven"
        url = uri("https://chocolateminecraft.com/maven")
    }
}

dependencies {
    // To change the versions see the gradle.properties files
    minecraft("com.mojang:minecraft:$minecraftVersion")

    implementation("net.fabricmc:fabric-loader:${property("loader_version")}")

    // Fabric API. This is technically optional, but you probably want it anyway.
    implementation("net.fabricmc.fabric-api:fabric-api:${property("fabric_api_version")}")

    // https://mvnrepository.com/artifact/org.projectlombok/lombok
    compileOnly("org.projectlombok:lombok:1.18.48")
    annotationProcessor("org.projectlombok:lombok:1.18.48")

    // https://github.com/TerraformersMC/ModMenu
    compileOnly("com.terraformersmc:modmenu:${property("modmenu_version")}")
    localRuntime("com.terraformersmc:modmenu:${property("modmenu_version")}")

    // https://modrinth.com/mod/xaeros-minimap
    compileOnly("xaero.minimap:xaerominimap-fabric-$minecraftVersion:${property("xaerominimap_version")}")
    localRuntime("xaero.minimap:xaerominimap-fabric-$minecraftVersion:${property("xaerominimap_version")}")

    // https://modrinth.com/mod/dev-auth-neo
    localRuntime("net.litetex.mcm:dev-auth-neo:${property("dev_auth_neo_version")}")
}

tasks.processResources {
    val props = mapOf(
        "version" to project.version.toString(),
        "loader_version" to project.property("loader_version") as String,
        "minecraft_dependency" to project.property("minecraft_dependency") as String
    )
    inputs.properties(props)

    filesMatching("fabric.mod.json") {
        expand(props)
    }
}

tasks.withType<JavaCompile>().configureEach {
    options.release = 25
}

java {
    // Loom will automatically attach sourcesJar to a RemapSourcesJar task and to the "build" task
    // if it is present.
    // If you remove this line, sources will not be generated.
    withSourcesJar()

    sourceCompatibility = VERSION_25
    targetCompatibility = VERSION_25
}

tasks.jar {
    val projectName = rootProject.name
    inputs.property("projectName", projectName)

    from(rootProject.file("LICENSE")) {
        rename { "${it}_$projectName" }
    }
}

// Collects the jars of all versions in the build directory of the root project
val collectJars by tasks.registering(Copy::class) {
    group = "build"
    description = "Copies the mod jars into the build directory of the root project."

    from(tasks.jar, tasks.named("sourcesJar"))
    into(rootProject.layout.buildDirectory.dir("libs"))
}

tasks.build {
    dependsOn(collectJars)
}

// configure the Modrinth publication
publishMods {
    val modVersion = property("mod_version") as String
    val changelogFile = rootProject.layout.projectDirectory.file("changelogs/$modVersion.md")

    file = tasks.jar.flatMap { it.archiveFile }
    displayName = "The Rettington Companion ${project.version}"
    changelog = providers.fileContents(changelogFile).asText.orElse("")
    type = STABLE
    modLoaders.add("fabric")
    dryRun = providers.gradleProperty("publishDryRun").isPresent

    modrinth {
        accessToken = providers.environmentVariable("MODRINTH_TOKEN")
        projectId = "mIz55oU8"
        minecraftVersions.add(minecraftVersion)
        environment = CLIENT_ONLY
        additionalFile(tasks.named("sourcesJar")) {
            type = SOURCES_JAR
        }
        requires("fabric-api")
        optional("modmenu")
    }
}

// configure the maven publication
publishing {
    publications {
        register<MavenPublication>("mavenJava") {
            from(components["java"])
        }
    }

    // See https://docs.gradle.org/current/userguide/publishing_maven.html for information on how to set up publishing.
    repositories {
        // Add repositories to publish to here.
        // Notice: This block does NOT have the same function as the block in the top level.
        // The repositories here will be used for publishing your artifact, not for
        // retrieving dependencies.
    }
}

loom {
    runs {
        named("client") {
            // Shares the run directory between all versions
            runDir = "../../run"
            property("devauth.enabled", "1")
        }
    }
}
