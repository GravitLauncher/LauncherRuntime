plugins {
    alias(libs.plugins.kotlin.jvm)
    id("java-library")
    alias(libs.plugins.javafx)
}

kotlin { jvmToolchain(25) }

tasks.jar {
    archiveFileName.set(project.name+".jar")
    manifest {
        attributes(
            "Module-Main-Class" to "pro.gravit.launcher.gui.JavaRuntimeModule",
            "Module-Config-Class" to "pro.gravit.launcher.gui.core.config.GuiModuleConfig",
            "Module-Config-Name" to "JavaRuntime"
        )
    }
}

javafx {
    version = libs.versions.javafx.get()
    modules("javafx.fxml", "javafx.controls", "javafx.web")
}

repositories {
    mavenCentral()
    mavenLocal()
    maven {
        url = uri("https://maven.gravitlauncher.com")
    }
}

dependencies {
    implementation(libs.gson)
    compileOnly(libs.slf4j.api)
    implementation(libs.gravit.runtime)
    runtimeOnly(libs.slf4j.simple)
    testRuntimeOnly(libs.junit.launcher)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
}

tasks.test {
    useJUnitPlatform()
}

// Local UI preview: no LaunchServer or account is required.
tasks.register<JavaExec>("previewAuth") {
    group = "application"
    description = "Open the AVRORA authorization screen in offline preview mode"
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("pro.gravit.launcher.gui.preview.PreviewLauncher")
    workingDir = project.projectDir
}

// Standalone offline preview needs only its own classes and JavaFX controls/FXML.
val previewJar by tasks.registering(Jar::class) {
    dependsOn(tasks.classes)
    archiveFileName.set("AVRORA-preview.jar")
    destinationDirectory.set(layout.buildDirectory.dir("preview-libs"))
    from(sourceSets["main"].output) {
        include("pro/gravit/launcher/gui/preview/**")
        include("pro/gravit/launcher/gui/core/config/DownloadDirectory.class")
    }
}
val stagePreview by tasks.registering(Sync::class) {
    dependsOn(previewJar)
    into(layout.buildDirectory.dir("avrora-preview"))
    from(previewJar) { into("lib") }
    from(configurations.runtimeClasspath) {
        include("javafx-base-*.jar", "javafx-graphics-*.jar", "javafx-controls-*.jar", "javafx-fxml-*.jar")
        into("lib")
    }
    from("runtime") { into("runtime") }
}
tasks.register<Zip>("packagePreview") {
    dependsOn(stagePreview)
    from(stagePreview)
    destinationDirectory.set(layout.buildDirectory.dir("distribution"))
    archiveFileName.set("AVRORA-launcher-win-x64.zip")
}

tasks.register<JavaExec>("runLauncherUpdater") {
    group = "application"
    description = "Install a verified Avrora release after the launcher exits"
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("pro.gravit.launcher.gui.core.update.LauncherUpdater")
}

val launcherUpdaterJar by tasks.registering(Jar::class) {
    archiveFileName.set("AVRORA-Updater.jar")
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    manifest.attributes("Main-Class" to "pro.gravit.launcher.gui.core.update.LauncherUpdater")
    from(sourceSets.main.get().output) {
        include("pro/gravit/launcher/gui/core/update/LauncherUpdater*.class")
        include("pro/gravit/launcher/gui/core/update/LauncherUpdateInstaller*.class")
        include("pro/gravit/launcher/gui/core/update/LauncherUpdateVerifier*.class")
        include("pro/gravit/launcher/gui/core/update/LauncherUpdateDownload*.class")
        include("pro/gravit/launcher/gui/core/update/LauncherRelease.class")
        include("pro/gravit/launcher/gui/core/update/LauncherTarget*.class")
    }
    from({
        configurations.runtimeClasspath.get().filter { artifact ->
            artifact.name.startsWith("kotlin-stdlib-") || artifact.name.startsWith("gson-")
        }.map { artifact -> zipTree(artifact) }
    }) {
        exclude("META-INF/*.SF", "META-INF/*.RSA", "META-INF/*.DSA", "**/module-info.class")
    }
}

tasks.test {
    dependsOn(launcherUpdaterJar)
    systemProperty("avrora.test.updaterJar", launcherUpdaterJar.get().archiveFile.get().asFile.absolutePath)
}
