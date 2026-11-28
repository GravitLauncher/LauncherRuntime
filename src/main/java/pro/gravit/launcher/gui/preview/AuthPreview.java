package pro.gravit.launcher.gui.preview;

import javafx.application.Application;
import javafx.fxml.FXMLLoader;
import javafx.scene.*;
import javafx.scene.control.*;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.input.ScrollEvent;
import javafx.scene.transform.Scale;
import java.net.URI;
import java.io.IOException;
import java.util.function.Consumer;
import javafx.scene.layout.*;
import javafx.stage.Stage;
import javafx.stage.StageStyle;
import javafx.stage.DirectoryChooser;
import java.io.File;
import pro.gravit.launcher.gui.core.config.DownloadDirectory;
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
    // Preview only: remembers the public demo account, never the entered password.
    private final java.util.prefs.Preferences preferences =
            java.util.prefs.Preferences.userNodeForPackage(AuthPreview.class);
    private String rememberedName = "";
    private double mainScale = 1.0;
    private Path downloadDirectory = DownloadDirectory.load();
    private record Account(String nickname, byte[] salt, byte[] hash) {}

    @Override public void start(Stage stage) throws Exception {
        this.stage = stage;
        try (var in = Files.newInputStream(runtime.resolve("runtime_ru.properties"))) {
            bundle = new PropertyResourceBundle(in);
        }
        addAccount("Guts", "AvroraTest164");
        stage.initStyle(StageStyle.UNDECORATED);
        stage.setResizable(false);
        stage.setTitle("AVRORA");
        Image launcherIcon = new Image(runtime.resolve("favicon.png").toUri().toString());
        if (!launcherIcon.isError()) stage.getIcons().setAll(launcherIcon);
        rememberedName = preferences.get("demoAccount", "");
        Account saved = accounts.get(key(rememberedName));
        if (saved != null && preferences.getBoolean("autoLogin", false)) showMain(saved.nickname());
        else showAuth();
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

    private void showAuth() throws Exception {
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
        CheckBox remember = (CheckBox) root.lookup("#savePassword");
        CheckBox auto = (CheckBox) root.lookup("#autoenter");
        remember.setSelected(!rememberedName.isEmpty());
        auto.setSelected(remember.isSelected() && preferences.getBoolean("autoLogin", false));
        remember.setOnAction(e -> {
            if (!remember.isSelected()) {
                auto.setSelected(false);
                rememberedName = "";
                preferences.remove("demoAccount");
                preferences.putBoolean("autoLogin", false);
            }
        });
        auto.setOnAction(e -> {
            if (auto.isSelected()) remember.setSelected(true);
            else preferences.putBoolean("autoLogin", false);
        });
        Button auth = (Button) root.lookup("#authButton");
        auth.setText("Авторизация");

        Label message = new Label();
        message.getStyleClass().add("preview-message");
        message.setWrapText(true);
        message.setMaxWidth(362);
        message.setMinHeight(26);
        ((VBox) content.getParent()).getChildren().add(message);
        Button registerLink = (Button) root.lookup("#createAccount");
        Button forgot = (Button) root.lookup("#forgotPass");
        registerLink.setText("Регистрация");
        forgot.setText("Сброс пароля");
        forgot.setOnAction(e -> openWebsite("resetPassword", message::setText));
        registerLink.setOnAction(e -> openWebsite("registration", message::setText));
        Runnable update = () -> {
            boolean ready = !login.getText().isBlank() && (!password.getText().isEmpty() || (remember.isSelected() && !rememberedName.isEmpty() && key(login.getText().strip()).equals(key(rememberedName))));
            auth.getStyleClass().removeAll("activeButton", "unactiveButton");
            auth.getStyleClass().add(ready ? "activeButton" : "unactiveButton");
            auth.setDisable(!ready);
            message.setText("");
        };
        remember.selectedProperty().addListener((o,a,b) -> update.run());
        login.textProperty().addListener((o,a,b) -> update.run());
        password.textProperty().addListener((o,a,b) -> update.run());
        auth.setOnAction(e -> {
            String nickname = login.getText().strip();
            String secret = password.getText();
                Account account = accounts.get(key(nickname));
                boolean demoSession = secret.isEmpty() && remember.isSelected()
                        && !rememberedName.isEmpty() && key(nickname).equals(key(rememberedName));
                if (account == null || (!demoSession && !MessageDigest.isEqual(account.hash(), hash(secret, account.salt())))) {
                    password.clear();
                    message.setText("Неверный никнейм или пароль."); return;
                }
                rememberedName = remember.isSelected() ? account.nickname() : "";
                if (rememberedName.isEmpty()) preferences.remove("demoAccount");
                else preferences.put("demoAccount", rememberedName);
                preferences.putBoolean("autoLogin", remember.isSelected() && auto.isSelected());
                password.clear();
                try { showMain(account.nickname()); }
                catch (Exception ex) { message.setText("Не удалось открыть главное окно."); ex.printStackTrace(); }
        });
        root.lookup("#settings").setVisible(false);
        wireWindow(root);
        update.run();
        install(root, 440, 460, false);
    }

    private void navigateAuth() {
        try { showAuth(); }
        catch (Exception ex) { ex.printStackTrace(); }
    }

    private void showMain(String nickname) throws Exception {
        Parent root = load("preview/main.fxml");
        ((Label) root.lookup("#nickname")).setText(nickname);
        ((Button) root.lookup("#logout")).setOnAction(e -> {
            rememberedName = "";
            preferences.remove("demoAccount");
            preferences.putBoolean("autoLogin", false);
            navigateAuth();
        });
        Label status = (Label) root.lookup("#status");
        ((Button) root.lookup("#play")).setOnAction(e -> status.setText("Игровой сервер пока не подключён"));
        ((Button) root.lookup("#support")).setOnAction(e -> openWebsite("support", status::setText));
        ((Button) root.lookup("#profile")).setOnAction(e -> openWebsite("profile", status::setText));
        wireSettings(root);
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
                item.setOnAction(e -> status.setText("Игровые файлы пока не подключены"));
            } else if ("showSettings".equals(item.getId())) {
                item.setOnAction(e -> ((Button) root.lookup("#settings")).fire());
            }
        }
        wireWindow(root);
        install(root, 1100, 700, true);
    }

    private void wireSettings(Parent root) {
        StackPane overlay = (StackPane) root.lookup("#settingsOverlay");
        TextField path = (TextField) root.lookup("#downloadPath");
        Label error = (Label) root.lookup("#downloadError");
        path.textProperty().addListener((o, a, b) -> error.setText(""));
        Runnable close = () -> {
            overlay.setVisible(false);
            overlay.setManaged(false);
        };
        ((Button) root.lookup("#settings")).setOnAction(e -> {
            path.setText(downloadDirectory.toString());
            error.setText("");
            overlay.setManaged(true);
            overlay.setVisible(true);
            ((Button) root.lookup("#closeSettings")).requestFocus();
        });
        ((Button) root.lookup("#browseDownloads")).setOnAction(e -> {
            DirectoryChooser chooser = new DirectoryChooser();
            chooser.setTitle("Выберите папку загрузки AVRORA");
            Path initial;
            try { initial = Path.of(path.getText().strip()).toAbsolutePath().normalize(); }
            catch (RuntimeException ex) { initial = downloadDirectory; }
            while (initial != null && !Files.isDirectory(initial)) initial = initial.getParent();
            if (initial != null) chooser.setInitialDirectory(initial.toFile());
            File selected = chooser.showDialog(stage);
            if (selected != null) path.setText(selected.toPath().toAbsolutePath().normalize().toString());
        });
        ((Button) root.lookup("#closeSettings")).setOnAction(e -> close.run());
        ((Button) root.lookup("#resetSettings")).setOnAction(e -> {
            path.setText(DownloadDirectory.defaultPath().toString());
        });
        ((Button) root.lookup("#applySettings")).setOnAction(e -> {
            try {
                if (path.getText().isBlank()) {
                    error.setText("Укажите папку загрузки."); return;
                }
                Path selected = Path.of(path.getText().strip());
                if (!selected.isAbsolute()) {
                    error.setText("Укажите полный путь к папке."); return;
                }
                selected = selected.normalize();
                if (selected.getParent() == null) {
                    error.setText("Выберите отдельную папку, а не весь диск."); return;
                }
                Files.createDirectories(selected);
                if (!Files.isDirectory(selected) || !Files.isWritable(selected)) {
                    error.setText("Нет доступа на запись. Выберите другую папку."); return;
                }
                DownloadDirectory.save(selected);
                downloadDirectory = selected;
                close.run();
            } catch (InvalidPathException ex) {
                error.setText("Некорректный путь к папке.");
            } catch (IOException | SecurityException ex) {
                error.setText("Не удалось создать папку или сохранить настройки. Проверьте права доступа.");
            }
        });
    }

    private void openWebsite(String action, Consumer<String> message) {
        Properties settings = new Properties();
        Path config = runtime.resolve("preview/website.properties");
        try (var in = Files.newBufferedReader(config)) {
            settings.load(in);
            String url = settings.getProperty(action, "").strip();
            if (url.isEmpty()) {
                message.accept("Адрес сайта пока не настроен.");
                return;
            }
            URI uri = URI.create(url);
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null
                    || uri.getUserInfo() != null) {
                message.accept("Укажите корректный HTTPS-адрес сайта.");
                return;
            }
            getHostServices().showDocument(uri.toASCIIString());
        } catch (IOException | RuntimeException ex) {
            message.accept("Не удалось открыть сайт. Проверьте website.properties.");
        }
    }

    private void wireWindow(Parent root) {
        ((Button) root.lookup("#exit")).setOnAction(e -> stage.close());
        ((Button) root.lookup("#minimize")).setOnAction(e -> stage.setIconified(true));
    }

    private static boolean isControl(Object target) {
        if (!(target instanceof Node node)) return false;
        for (Node n = node; n != null; n = n.getParent()) {
            if ("settingsOverlay".equals(n.getId()) || n instanceof ButtonBase || n instanceof TextInputControl
                    || n instanceof ComboBoxBase || n instanceof MenuButton || n instanceof Slider) return true;
        }
        return false;
    }

    private static final double MIN_SCALE = 0.65;
    private static final double MAX_SCALE = 1.50;
    private static final double EDGE = 7;

    private static double clamp(double value) {
        return Math.max(MIN_SCALE, Math.min(MAX_SCALE, value));
    }

    private void resizeMain(double scale, double x, double y, double width, double height) {
        mainScale = clamp(scale);
        stage.setWidth(width * mainScale);
        stage.setHeight(height * mainScale);
        stage.setX(x);
        stage.setY(y);
    }

    private void install(Parent root, double width, double height, boolean scalable) {
        // Keep the original FXML layout at its design dimensions. Scale the entire
        // live scene uniformly, rather than resizing individual controls.
        Region design = (Region) root;
        design.setManaged(false);
        design.resize(width, height);
        Scale transform = new Scale(1, 1, 0, 0);
        design.getTransforms().add(transform);
        Pane viewport = new Pane(design) {
            @Override protected void layoutChildren() {
                design.resizeRelocate(0, 0, width, height);
                double factor = Math.min(getWidth() / width, getHeight() / height);
                if (factor <= 0) return;
                transform.setX(factor);
                transform.setY(factor);
                design.setTranslateX((getWidth() - width * factor) / 2);
                design.setTranslateY((getHeight() - height * factor) / 2);
            }
        };
        viewport.setStyle("-fx-background-color: #101010;");
        double initial = scalable ? mainScale : 1;
        Scene scene = new Scene(viewport, width * initial, height * initial, Color.web("#101010"));
        // Undecorated stages have no OS resize borders; implement all eight
        // directions and Alt+drag from empty space explicitly.
        final double[] press = new double[6];
        final int[] edges = new int[2];
        final boolean[] moving = {false};
        final boolean[] resizing = {false};

        scene.addEventFilter(MouseEvent.MOUSE_MOVED, e -> {
            if (!scalable || moving[0] || resizing[0]) return;
            int h = e.getSceneX() <= EDGE ? -1 : e.getSceneX() >= scene.getWidth() - EDGE ? 1 : 0;
            int v = e.getSceneY() <= EDGE ? -1 : e.getSceneY() >= scene.getHeight() - EDGE ? 1 : 0;
            scene.setCursor(h == -1 && v == -1 ? Cursor.NW_RESIZE
                    : h == 1 && v == -1 ? Cursor.NE_RESIZE
                    : h == -1 && v == 1 ? Cursor.SW_RESIZE
                    : h == 1 && v == 1 ? Cursor.SE_RESIZE
                    : h == -1 ? Cursor.W_RESIZE : h == 1 ? Cursor.E_RESIZE
                    : v == -1 ? Cursor.N_RESIZE : v == 1 ? Cursor.S_RESIZE : Cursor.DEFAULT);
        });
        scene.addEventFilter(MouseEvent.MOUSE_PRESSED, e -> {
            moving[0] = resizing[0] = false;
            if (e.getButton() != MouseButton.PRIMARY) return;
            int h = e.getSceneX() <= EDGE ? -1 : e.getSceneX() >= scene.getWidth() - EDGE ? 1 : 0;
            int v = e.getSceneY() <= EDGE ? -1 : e.getSceneY() >= scene.getHeight() - EDGE ? 1 : 0;
            if (scalable && (h != 0 || v != 0 || (e.isAltDown() && !isControl(e.getTarget())))) {
                if (h == 0 && v == 0) { h = 1; v = 1; }
                edges[0] = h; edges[1] = v;
                resizing[0] = true;
            } else if (!isControl(e.getTarget())) {
                moving[0] = true;
            } else return;
            press[0] = e.getScreenX(); press[1] = e.getScreenY();
            press[2] = stage.getX(); press[3] = stage.getY();
            press[4] = stage.getWidth(); press[5] = stage.getHeight();
            if (resizing[0]) e.consume();
        });
        scene.addEventFilter(MouseEvent.MOUSE_DRAGGED, e -> {
            if (!e.isPrimaryButtonDown()) return;
            double dx = e.getScreenX() - press[0];
            double dy = e.getScreenY() - press[1];
            if (resizing[0]) {
                double oldScale = press[4] / width;
                double sx = edges[0] == 0 ? 0 : dx * edges[0] / width;
                double sy = edges[1] == 0 ? 0 : dy * edges[1] / height;
                double delta = Math.abs(sx) >= Math.abs(sy) ? sx : sy;
                double next = clamp(oldScale + delta);
                double x = edges[0] < 0 ? press[2] + press[4] - width * next : press[2];
                double y = edges[1] < 0 ? press[3] + press[5] - height * next : press[3];
                resizeMain(next, x, y, width, height);
                e.consume();
            } else if (moving[0]) {
                stage.setX(press[2] + dx);
                stage.setY(press[3] + dy);
                e.consume();
            }
        });
        scene.addEventFilter(MouseEvent.MOUSE_RELEASED, e -> {
            boolean wasResizing = resizing[0];
            moving[0] = resizing[0] = false;
            if (wasResizing) e.consume();
        });
        if (scalable) {
            scene.addEventFilter(ScrollEvent.SCROLL, e -> {
                if (!e.isControlDown() || e.getDeltaY() == 0) return;
                double next = clamp(mainScale + (e.getDeltaY() > 0 ? 0.05 : -0.05));
                resizeMain(next, stage.getX(), stage.getY(), width, height);
                e.consume();
            });
            scene.setOnKeyPressed(e -> {
                if (e.isControlDown() && (e.getCode() == javafx.scene.input.KeyCode.DIGIT0
                        || e.getCode() == javafx.scene.input.KeyCode.NUMPAD0)) {
                    resizeMain(1, stage.getX(), stage.getY(), width, height);
                    e.consume();
                }
            });
        }
        stage.setScene(scene);
        stage.setWidth(width * initial);
        stage.setHeight(height * initial);
        stage.centerOnScreen();
    }
}
