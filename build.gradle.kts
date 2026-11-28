plugins {
    id("java-library")
    id("org.openjfx.javafxplugin") version "0.1.0"
}

java {
    sourceCompatibility = JavaVersion.VERSION_21
    targetCompatibility = JavaVersion.VERSION_21
}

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
    version = "22"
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
    compileOnly("org.slf4j:slf4j-api:2.0.9")
    implementation("com.gravitlauncher.launcher:launcher-runtime:5.7.13")
    runtimeOnly("org.slf4j:slf4j-simple:2.0.18")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    testImplementation(platform("org.junit:junit-bom:5.10.0"))
    testImplementation("org.junit.jupiter:junit-jupiter")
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
