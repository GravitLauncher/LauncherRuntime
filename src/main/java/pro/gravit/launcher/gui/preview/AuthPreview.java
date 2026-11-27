package pro.gravit.launcher.gui.preview;

import javafx.application.Application;
import javafx.fxml.FXMLLoader;
import javafx.scene.*;
import javafx.scene.control.*;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.*;
import javafx.stage.Stage;
import javafx.stage.StageStyle;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.paint.Color;
import javafx.scene.image.Image;
import java.nio.file.*;
import java.util.*;
import java.security.*;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

/** Local UI demonstration only. Never authenticates against the Gravit backend. */
public final class AuthPreview extends Application {
    private final Map<String, Account> accounts = new HashMap<>();
    private final SecureRandom random = new SecureRandom();
    private final Path runtime = Path.of("runtime").toAbsolutePath();
    private ResourceBundle bundle;
    private Stage stage;
    private String rememberedName = "";
    private record Account(String nickname, byte[] salt, byte[] hash) {}

    @Override public void start(Stage stage) throws Exception {
        this.stage = stage;
        try (var in = Files.newInputStream(runtime.resolve("runtime_ru.properties"))) {
            bundle = new PropertyResourceBundle(in);
        }
        addAccount("Guts", "AvroraTest164");
        stage.initStyle(StageStyle.UNDECORATED);
        stage.setResizable(false);
        stage.setTitle("AVRORA — тестовый режим");
        showAuth(false);
        stage.show();
    }

    private byte[] hash(String password, byte[] salt) {
        PBEKeySpec spec = new PBEKeySpec(password.toCharArray(), salt, 120000, 256);
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException(ex);
        } finally { spec.clearPassword(); }
    }

    private static String key(String nickname) { return nickname.toLowerCase(Locale.ROOT); }

    private void addAccount(String nickname, String password) {
        byte[] salt = new byte[16];
        random.nextBytes(salt);
        accounts.put(key(nickname), new Account(nickname, salt, hash(password, salt)));
    }

    private Parent load(String file) throws Exception {
        return FXMLLoader.load(runtime.resolve(file).toUri().toURL(), bundle);
    }

    private void showAuth(boolean registration) throws Exception {
        Parent root = load("scenes/login/login.fxml");
        Parent method = load("scenes/login/methods/loginpassword.fxml");
        StackPane content = (StackPane) root.lookup("#content");
        content.getChildren().setAll(method);
        ComboBox<?> methods = (ComboBox<?>) root.lookup("#authList");
        methods.setVisible(false);
        methods.setManaged(false);
        TextField login = (TextField) root.lookup("#login");
        PasswordField password = (PasswordField) root.lookup("#password");
        login.setPromptText("Никнейм");
        password.setPromptText("Пароль");
        login.setText(rememberedName);
        CheckBox remember = (CheckBox) root.lookup("#autoenter");
        remember.setText("Запомнить никнейм");
        remember.setSelected(!rememberedName.isEmpty());
        remember.setVisible(!registration);
        remember.setManaged(!registration);
        Label heading = (Label) root.lookup(".auth-heading");
        Button auth = (Button) root.lookup("#authButton");
        heading.setText(registration ? "РЕГИСТРАЦИЯ" : "");
        heading.setVisible(registration);
        heading.setManaged(registration);
        auth.setText(registration ? "Создать аккаунт" : "Авторизация");
        PasswordField confirm = new PasswordField();
        confirm.setPromptText("Повторите пароль");
        confirm.setPrefHeight(46);
        confirm.setAlignment(Pos.CENTER);
        if (registration) ((VBox) method).getChildren().add(confirm);

        Label message = new Label();
        message.getStyleClass().add("preview-message");
        message.setWrapText(true);
        message.setMaxWidth(362);
        message.setMinHeight(26);
        ((VBox) content.getParent()).getChildren().add(message);
        Button registerLink = (Button) root.lookup("#createAccount");
        Button forgot = (Button) root.lookup("#forgotPass");
        registerLink.setText(registration ? "Назад ко входу" : "Регистрация");
        forgot.setText("Сброс пароля");
        forgot.setOnAction(e -> message.setText("Сброс пароля будет доступен после подключения сервера."));
        registerLink.setOnAction(e -> navigateAuth(!registration));
        Runnable update = () -> {
            boolean ready = !login.getText().isBlank() && !password.getText().isEmpty()
                    && (!registration || !confirm.getText().isEmpty());
            auth.getStyleClass().removeAll("activeButton", "unactiveButton");
            auth.getStyleClass().add(ready ? "activeButton" : "unactiveButton");
            auth.setDisable(!ready);
            message.setText("");
        };
        login.textProperty().addListener((o,a,b) -> update.run());
        password.textProperty().addListener((o,a,b) -> update.run());
        confirm.textProperty().addListener((o,a,b) -> update.run());
        auth.setOnAction(e -> {
            String nickname = login.getText().strip();
            String secret = password.getText();
            if (registration) {
                if (!nickname.matches("[A-Za-z0-9_]{3,16}")) {
                    message.setText("Никнейм: 3–16 латинских букв, цифр или _."); return;
                }
                if (secret.length() < 8 || secret.length() > 128) {
                    message.setText("Пароль должен содержать от 8 до 128 символов."); return;
                }
                if (!secret.equals(confirm.getText())) {
                    message.setText("Пароли не совпадают."); return;
                }
                if (accounts.containsKey(key(nickname))) {
                    message.setText("Этот никнейм уже занят."); return;
                }
                addAccount(nickname, secret);
                rememberedName = nickname;
                password.clear();
                confirm.clear();
                navigateAuth(false);
            } else {
                Account account = accounts.get(key(nickname));
                if (account == null || !MessageDigest.isEqual(account.hash(), hash(secret, account.salt()))) {
                    password.clear();
                    message.setText("Неверный никнейм или пароль."); return;
                }
                rememberedName = remember.isSelected() ? account.nickname() : "";
                password.clear();
                try { showMain(account.nickname()); }
                catch (Exception ex) { message.setText("Не удалось открыть главное окно."); ex.printStackTrace(); }
            }
        });
        root.lookup("#settings").setVisible(false);
        wireWindow(root);
        update.run();
        install(root, 440, registration ? 500 : 460);
    }

    private void navigateAuth(boolean register) {
        try { showAuth(register); }
        catch (Exception ex) { ex.printStackTrace(); }
    }

    private void showMain(String nickname) throws Exception {
        Parent root = load("preview/main.fxml");
        ((Label) root.lookup("#nickname")).setText(nickname);
        ((Button) root.lookup("#logout")).setOnAction(e -> navigateAuth(false));
        Label status = (Label) root.lookup("#status");
        ((Button) root.lookup("#play")).setOnAction(e -> status.setText("Тестовый режим — запуск игры отключён"));
        ((Button) root.lookup("#support")).setOnAction(e -> status.setText("Поддержка пока не подключена"));
        ((Button) root.lookup("#profile")).setOnAction(e -> status.setText("Профиль: " + nickname));
        ((Button) root.lookup("#settings")).setOnAction(e -> status.setText("Настройки появятся в следующей версии"));
        Path photo = runtime.resolve("images/avrora/background.jpg");
        if (Files.isRegularFile(photo)) {
            Region surface = (Region) root.lookup("#photo");
            Image loaded = new Image(photo.toUri().toString());
            if (!loaded.isError()) {
                // Cover the panel without stretching or changing the image proportions.
                surface.setBackground(new Background(new BackgroundImage(
                        loaded, BackgroundRepeat.NO_REPEAT, BackgroundRepeat.NO_REPEAT,
                        BackgroundPosition.CENTER, new BackgroundSize(100, 100, true, true, false, true))));
            }
        }
        MenuButton menu = (MenuButton) root.lookup(".more");
        for (MenuItem item : menu.getItems()) {
            if ("checkFiles".equals(item.getId())) {
                item.setOnAction(e -> status.setText("Проверка файлов недоступна в тестовом режиме"));
            } else if ("showSettings".equals(item.getId())) {
                item.setOnAction(e -> ((Button) root.lookup("#settings")).fire());
            }
        }
        wireWindow(root);
        install(root, 1100, 700);
    }

    private void wireWindow(Parent root) {
        ((Button) root.lookup("#exit")).setOnAction(e -> stage.close());
        ((Button) root.lookup("#minimize")).setOnAction(e -> stage.setIconified(true));
        double[] offset = new double[2];
        boolean[] dragging = {false};
        root.addEventFilter(MouseEvent.MOUSE_PRESSED, e -> {
            dragging[0] = false;
            if (e.getButton() != MouseButton.PRIMARY) return;
            if (!(e.getTarget() instanceof Node node)) return;
            for (Node n = node; n != null; n = n.getParent()) {
                if (n instanceof ButtonBase || n instanceof TextInputControl || n instanceof ComboBoxBase || n instanceof MenuButton
                    || "createAccount".equals(n.getId()) || "forgotPass".equals(n.getId())) return;
            }
            offset[0] = e.getScreenX() - stage.getX();
            offset[1] = e.getScreenY() - stage.getY();
            dragging[0] = true;
        });
        root.addEventFilter(MouseEvent.MOUSE_DRAGGED, e -> {
            if (dragging[0] && e.isPrimaryButtonDown()) {
                stage.setX(e.getScreenX() - offset[0]);
                stage.setY(e.getScreenY() - offset[1]);
                e.consume();
            }
        });
        root.addEventFilter(MouseEvent.MOUSE_RELEASED, e -> dragging[0] = false);
    }

    private void install(Parent root, double width, double height) {
        stage.setScene(new Scene(root, width, height, Color.web("#141414")));
        stage.sizeToScene();
        stage.centerOnScreen();
    }
}
