package pro.gravit.launcher.gui.scenes.servermenu;

import javafx.scene.control.ButtonBase;
import javafx.scene.control.Alert;
import javafx.scene.control.TextArea;
import pro.gravit.launcher.gui.core.service.AvroraNewsFeed;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.HBox;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import pro.gravit.launcher.core.api.features.ProfileFeatureAPI;
import pro.gravit.launcher.core.backend.LauncherBackendAPIHolder;
import pro.gravit.launcher.gui.core.JavaFXApplication;
import pro.gravit.launcher.gui.components.UserBlock;
import pro.gravit.launcher.gui.helper.LookupHelper;
import pro.gravit.launcher.gui.core.impl.FxScene;
import pro.gravit.launcher.gui.scenes.interfaces.SceneSupportUserBlock;

import java.util.*;

public class ServerMenuScene extends FxScene implements SceneSupportUserBlock {
    private static final Logger logger =
            LoggerFactory.getLogger(ServerMenuScene.class);

    private UserBlock userBlock;

    public ServerMenuScene(JavaFXApplication application) {
        super("scenes/servermenu/servermenu.fxml", application);
    }

    @Override
    public void doInit() {
        this.userBlock = use(layout, UserBlock::new);
        LookupHelper.<ButtonBase>lookup(header, "#controls", "#settings").setOnAction((e) -> {
            try {
                switchScene(application.gui.globalSettingsScene);
            } catch (Exception exception) {
                errorHandle(exception);
            }
        });
        ScrollPane scrollPane = LookupHelper.lookup(layout, "#servers");
        scrollPane.setOnScroll(e -> {
            double widthContent = scrollPane.getWidth();
            double offset = (widthContent * 0.15) / (scrollPane.getContent().getBoundsInLocal().getWidth() - widthContent) * Math.signum(e.getDeltaY());
            scrollPane.setHvalue(scrollPane.getHvalue() - offset);
        });
        ButtonBase newsButton = LookupHelper.lookup(layout, "#avroraNews");
        String origin = System.getenv("AVRORA_BACKEND_URL");
        if (origin != null && !origin.isBlank()) {
            try {
                AvroraNewsFeed news = new AvroraNewsFeed(origin);
                newsButton.setVisible(true);
                newsButton.setOnAction(event -> showNews(newsButton, news));
            } catch (IllegalArgumentException failure) {
                logger.warn("Invalid AVRORA_BACKEND_URL");
            }
        }
        isResetOnShow = true;
    }

    @Override
    public void reset() {
        List<ProfileFeatureAPI.ClientProfile> profiles = application.profileService.getProfiles() == null
                ? new ArrayList<>()
                : new ArrayList<>(application.profileService.getProfiles());
        profiles.sort(Comparator.comparing(ProfileFeatureAPI.ClientProfile::getName,
                Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER)));
        application.serverButtonCacheService.syncProfiles(profiles);
        ScrollPane scrollPane = LookupHelper.lookup(layout, "#servers");
        HBox serverList = (HBox) scrollPane.getContent();
        serverList.setSpacing(20);
        serverList.getChildren().clear();
        int createdButtons = 0;
        int reusedButtons = 0;
        for (int index = 0; index < profiles.size(); index++) {
            ProfileFeatureAPI.ClientProfile profile = profiles.get(index);
            if (application.serverButtonCacheService.contains(profile.getUUID())) {
                reusedButtons++;
            } else {
                createdButtons++;
            }
            application.serverButtonCacheService.attachMenuButton(profile, serverList, index,
                    () -> openServer(profile));
        }
        refreshServerPings(profiles);
        logger.debug("ServerMenu reset profileCount={} createdButtons={} reusedButtons={} currentProfile={}",
                profiles.size(), createdButtons, reusedButtons,
                application.profileService.getCurrentProfile() == null
                        ? "null"
                        : application.profileService.getCurrentProfile().getName());
        userBlock.reset();
    }

    private void openServer(ProfileFeatureAPI.ClientProfile profile) {
        changeServer(profile);
        try {
            switchScene(application.gui.serverInfoScene);
        } catch (Exception e) {
            errorHandle(e);
        }
    }

    private void showNews(ButtonBase button, AvroraNewsFeed news) {
        button.setDisable(true);
        news.load(0).whenComplete((items, failure) -> contextHelper.runInFxThread(() -> {
            button.setDisable(false);
            if (layout.getScene() == null) return;
            Alert dialog = new Alert(Alert.AlertType.INFORMATION);
            dialog.initOwner(layout.getScene().getWindow());
            dialog.setTitle("Новости Avrora");
            dialog.setHeaderText(null);
            if (failure != null || items.isEmpty()) {
                dialog.setContentText(failure != null ? "Не удалось загрузить новости." : "Новостей пока нет.");
            } else {
                String text = items.stream().map(item -> item.getTitle() + "\n" + item.getBody())
                        .collect(java.util.stream.Collectors.joining("\n\n"));
                TextArea content = new TextArea(text);
                content.setEditable(false);
                content.setWrapText(true);
                content.setPrefSize(540, 360);
                dialog.getDialogPane().setContent(content);
            }
            dialog.show();
        }));
    }

    private void refreshServerPings(List<ProfileFeatureAPI.ClientProfile> profiles) {
        String origin = System.getenv("AVRORA_BACKEND_URL");
        if (origin != null && !origin.isBlank()) {
            refreshAvroraCatalog(profiles, origin);
            return;
        }
        for (ProfileFeatureAPI.ClientProfile profile : profiles) {
            LauncherBackendAPIHolder.getApi().pingProfileServers(profile).thenAccept(result ->
                    contextHelper.runInFxThread(() -> application.pingService.addReport(profile.getUUID(), result)));
        }
    }

    private void refreshAvroraCatalog(List<ProfileFeatureAPI.ClientProfile> profiles, String origin) {
        application.pingService.clear();
        try {
            new pro.gravit.launcher.gui.core.service.AvroraServerCatalog(origin).load()
                    .thenAccept(catalog -> contextHelper.runInFxThread(() -> {
                        for (var profile : profiles) {
                            String serverId = System.getProperty("avrora.catalog.profile." + profile.getUUID(),
                                    profile.getUUID().toString());
                            var server = catalog.get(serverId);
                            if (server == null) continue;
                            Integer online = server.getPlayersOnline();
                            String statusText = "ONLINE".equals(server.getStatus())
                                    ? (online == null ? "?" : Integer.toString(online))
                                    : "MAINTENANCE".equals(server.getStatus()) && server.getMaintenanceMessage() != null
                                      ? server.getMaintenanceMessage()
                                      : server.getStatus();
                            application.pingService.getPingReportProperty(profile.getUUID()).set(
                                    new pro.gravit.launcher.gui.core.service.PingService.PingServerReport(
                                            profile.getUUID(), server.getMaxPlayers(), online == null ? 0 : online, statusText));
                        }
                    })).exceptionally(failure -> {
                        logger.warn("Avrora catalog request failed ({})", failure.getClass().getSimpleName());
                        return null;
                    });
        } catch (IllegalArgumentException failure) {
            logger.warn("Invalid AVRORA_BACKEND_URL");
        }
    }

    @Override
    public UserBlock getUserBlock() {
        return userBlock;
    }

    @Override
    public String getName() {
        return "serverMenu";
    }

    private void changeServer(ProfileFeatureAPI.ClientProfile profile) {
        application.profileService.setCurrentProfile(profile);
        application.runtimeSettings.lastProfile = profile.getUUID();
    }
}
