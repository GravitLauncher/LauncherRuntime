package pro.gravit.launcher.gui.preview;

import javafx.application.Application;
import javafx.fxml.FXMLLoader;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.TextField;
import javafx.scene.layout.StackPane;
import javafx.stage.Stage;
import javafx.stage.StageStyle;
import java.nio.file.Path;
import java.nio.file.Files;
import java.util.PropertyResourceBundle;
import java.util.ResourceBundle;

/** Offline visual preview. Does not connect to a server or store credentials. */
public final class AuthPreview extends Application {
    public static void main(String[] args) { launch(args); }

    @Override public void start(Stage stage) throws Exception {
        Path runtime = Path.of("runtime").toAbsolutePath();
        ResourceBundle bundle;
        try (var in = Files.newInputStream(runtime.resolve("runtime_ru.properties"))) {
            bundle = new PropertyResourceBundle(in);
        }
        Parent root = FXMLLoader.load(runtime.resolve("scenes/login/login.fxml").toUri().toURL(), bundle);
        Parent method = FXMLLoader.load(runtime.resolve("scenes/login/methods/loginpassword.fxml").toUri().toURL(), bundle);
        ((StackPane) root.lookup("#content")).getChildren().setAll(method);
        ComboBox<?> methods = (ComboBox<?>) root.lookup("#authList");
        methods.setVisible(false);
        methods.setManaged(false);
        TextField login = (TextField) root.lookup("#login");
        TextField password = (TextField) root.lookup("#password");
        login.setPromptText("Никнейм");
        password.setPromptText("Пароль");
        Button auth = (Button) root.lookup("#authButton");
        Runnable update = () -> {
            boolean ready = !login.getText().isBlank() && !password.getText().isEmpty();
            auth.getStyleClass().removeAll("activeButton", "unactiveButton");
            auth.getStyleClass().add(ready ? "activeButton" : "unactiveButton");
        };
        login.textProperty().addListener((o, a, b) -> update.run());
        password.textProperty().addListener((o, a, b) -> update.run());
        auth.setOnAction(event -> {
            if (login.getText().isBlank() || password.getText().isEmpty()) return;
            password.clear();
            auth.setText("ТЕСТОВЫЙ РЕЖИМ");
            javafx.animation.PauseTransition pause = new javafx.animation.PauseTransition(javafx.util.Duration.seconds(2));
            pause.setOnFinished(e -> auth.setText("ВОЙТИ"));
            pause.play();
        });
        ((Button) root.lookup("#exit")).setOnAction(e -> stage.close());
        ((Button) root.lookup("#minimize")).setOnAction(e -> stage.setIconified(true));
        ((Button) root.lookup("#settings")).setVisible(false);
        stage.initStyle(StageStyle.UNDECORATED);
        stage.setTitle("AVRORA Project — preview");
        stage.setResizable(false);
        Scene scene = new Scene(root);
        stage.setScene(scene);
        final double[] offset = new double[2];
        var header = root.lookup("#header");
        header.setOnMousePressed(e -> { offset[0] = e.getSceneX(); offset[1] = e.getSceneY(); });
        header.setOnMouseDragged(e -> { stage.setX(e.getScreenX() - offset[0]); stage.setY(e.getScreenY() - offset[1]); });
        update.run();
        stage.show();
    }
}
