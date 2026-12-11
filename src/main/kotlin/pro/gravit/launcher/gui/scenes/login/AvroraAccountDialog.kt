package pro.gravit.launcher.gui.scenes.login

import javafx.application.Platform
import javafx.geometry.Insets
import javafx.scene.control.Button
import javafx.scene.control.ButtonType
import javafx.scene.control.Dialog
import javafx.scene.control.Label
import javafx.scene.control.PasswordField
import javafx.scene.control.TextField
import javafx.scene.layout.VBox
import javafx.stage.Window
import pro.gravit.launcher.gui.core.service.AvroraApiException
import pro.gravit.launcher.gui.core.service.AvroraAuthentication
import java.util.concurrent.CompletableFuture

object AvroraAccountDialog {
    @JvmStatic
    fun show(owner: Window, api: AvroraAuthentication) {
        val username = TextField().apply { promptText = "Имя пользователя" }
        val email = TextField().apply { promptText = "Электронная почта" }
        val password = PasswordField().apply { promptText = "Пароль" }
        val token = TextField().apply { promptText = "Код из письма" }
        val register = Button("Создать аккаунт")
        val resend = Button("Отправить письмо повторно")
        val verify = Button("Подтвердить почту")
        val status = Label().apply { isWrapText = true }
        val dialog = Dialog<ButtonType>().apply {
            initOwner(owner)
            title = "Регистрация и подтверждение почты"
            dialogPane.buttonTypes.add(ButtonType.CLOSE)
            dialogPane.content = VBox(8.0, username, email, password, register, token, verify, resend, status).apply {
                padding = Insets(12.0)
                prefWidth = 360.0
            }
        }

        val actions = listOf(register, resend, verify)
        fun submit(request: CompletableFuture<Unit>, success: () -> String) {
            actions.forEach { it.isDisable = true }
            status.text = "Отправляем запрос…"
            request.whenComplete { _, failure ->
                Platform.runLater {
                    if (dialog.isShowing) {
                        val apiError = (failure?.cause ?: failure) as? AvroraApiException
                        status.text = when {
                            failure == null -> success()
                            apiError?.status == 400 -> "Проверьте введённые данные или срок действия кода."
                            apiError?.status == 429 -> "Слишком много запросов. Попробуйте позже."
                            else -> "Сервис недоступен. Попробуйте позже."
                        }
                        actions.forEach { it.isDisable = false }
                    }
                }
            }
        }

        register.setOnAction {
            val secret = password.text
            if (username.text.isBlank() || email.text.isBlank() || secret.isBlank()) {
                status.text = "Введите имя, почту и пароль."
            } else {
                password.clear()
                submit(api.register(username.text.trim(), email.text.trim(), secret)) {
                    token.requestFocus()
                    "Проверьте почту и введите код из письма."
                }
            }
        }
        resend.setOnAction {
            if (email.text.isBlank()) status.text = "Введите электронную почту."
            else submit(api.resendVerification(email.text.trim())) { "Проверьте почту." }
        }
        verify.setOnAction {
            if (token.text.isBlank()) status.text = "Введите код из письма."
            else submit(api.verifyEmail(token.text.trim())) {
                token.clear()
                "Почта подтверждена. Закройте окно и войдите в аккаунт."
            }
        }
        dialog.setOnHidden {
            password.clear()
            token.clear()
        }
        dialog.show()
    }
}
