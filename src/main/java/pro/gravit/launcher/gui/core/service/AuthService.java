package pro.gravit.launcher.gui.core.service;

import javafx.beans.property.SimpleObjectProperty;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import javafx.beans.value.ObservableValue;
import pro.gravit.launcher.base.Launcher;
import pro.gravit.launcher.base.LauncherConfig;
import pro.gravit.launcher.base.request.auth.password.AuthAESPassword;
import pro.gravit.launcher.base.request.auth.password.AuthPlainPassword;
import pro.gravit.launcher.core.api.method.AuthMethod;
import pro.gravit.launcher.core.api.method.AuthMethodPassword;
import pro.gravit.launcher.core.api.model.SelfUser;
import pro.gravit.launcher.gui.core.JavaFXApplication;
import pro.gravit.utils.helper.SecurityHelper;

public class AuthService {
    private static final Logger logger = LoggerFactory.getLogger(AuthService.class);
    private final LauncherConfig config = Launcher.getConfig();
    private final JavaFXApplication application;
    public final SimpleObjectProperty<SelfUser> user = new SimpleObjectProperty<>();
    public final ObservableValue<String> username = user.map(user -> user == null ? "Player" : user.getUsername());
    private AuthMethod authAvailability;
    private final AvroraLauncherSession avroraSession = AvroraLauncherSession.fromEnvironment();

    public AuthService(JavaFXApplication application) {
        this.application = application;
    }

    public AuthMethodPassword makePassword(String plainPassword) {
        if (config.passwordEncryptKey != null) {
            try {
                return new AuthAESPassword(encryptAESPassword(plainPassword));
            } catch (Exception ignored) {
            }
        }
        return new AuthPlainPassword(plainPassword);
    }

    private byte[] encryptAESPassword(String password) throws Exception {
        return SecurityHelper.encrypt(Launcher.getConfig().passwordEncryptKey, password);
    }

    public void setUser(SelfUser user) {
        this.user.set(user);
    }

    public void setAuthAvailability(AuthMethod info) {
        this.authAvailability = info;
    }

    public AuthMethod getAuthAvailability() {
        return authAvailability;
    }

    public boolean isFeatureAvailable(String name) {
        return authAvailability.getFeatures() != null && authAvailability.getFeatures().contains(name);
    }

    public String getUsername() {
        return username.getValue();
    }

    public String getMainRole() {
        return "";
    }

    public boolean checkPermission(String name) {
        if (user.get() == null || user.get().getPermissions() == null) {
            return false;
        }
        return user.get().getPermissions().hasPerm(name);
    }

    public boolean checkDebugPermission(String name) {
        return application.isDebugMode() || (!application.guiModuleConfig.disableDebugPermissions &&
                checkPermission("launcher.debug."+name));
    }

    public AvroraLauncherSession getAvroraSession() {
        return avroraSession;
    }

    public void exit() {
        if (avroraSession != null) {
            avroraSession.logout().exceptionally(failure -> {
                logger.warn("Avrora session revocation failed ({})", failure.getClass().getSimpleName());
                return null;
            });
        }
        user.set(null);
        //.profile = null;
    }
}
