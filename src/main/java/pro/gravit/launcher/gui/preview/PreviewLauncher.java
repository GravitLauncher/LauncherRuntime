package pro.gravit.launcher.gui.preview;

import javafx.application.Application;

/** Plain JVM entry point for JavaFX on the Gradle runtime classpath. */
public final class PreviewLauncher {
    private PreviewLauncher() {}

    public static void main(String[] args) {
        Application.launch(AuthPreview.class, args);
    }
}
