package uz.ochilgram.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import uz.ochilgram.app.audio.SoundFeedbackManager
import uz.ochilgram.app.audio.VoicePlayerAndRecorder
import uz.ochilgram.app.settings.AccessibilityPrefs
import uz.ochilgram.app.tdlib.AuthState
import uz.ochilgram.app.tdlib.ChatSummary
import uz.ochilgram.app.tdlib.TelegramManager
import uz.ochilgram.app.ui.AccessibilitySettingsScreen
import uz.ochilgram.app.ui.ChatListScreen
import uz.ochilgram.app.ui.ChatScreen
import uz.ochilgram.app.ui.LoginScreen

class MainActivity : ComponentActivity() {
    private lateinit var telegram: TelegramManager
    private lateinit var prefs: AccessibilityPrefs
    private lateinit var soundManager: SoundFeedbackManager
    private lateinit var voiceHelper: VoicePlayerAndRecorder

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        telegram = TelegramManager(applicationContext)
        prefs = AccessibilityPrefs(applicationContext)
        soundManager = SoundFeedbackManager(applicationContext)
        voiceHelper = VoicePlayerAndRecorder(applicationContext)

        telegram.start()

        setContent {
            MaterialTheme {
                val authState by telegram.authState.collectAsState()
                val authError by telegram.authError.collectAsState()
                val chats by telegram.chats.collectAsState()
                val messages by telegram.messages.collectAsState()
                val settings by prefs.state.collectAsState()

                var currentChat by remember { mutableStateOf<ChatSummary?>(null) }
                var showSettings by remember { mutableStateOf(false) }

                BackHandler(enabled = showSettings || currentChat != null) {
                    when {
                        showSettings -> showSettings = false
                        currentChat != null -> {
                            voiceHelper.stopPlaying()
                            telegram.closeChat()
                            currentChat = null
                        }
                    }
                }

                if (authState != AuthState.Ready) {
                    LoginScreen(
                        authState = authState,
                        error = authError,
                        onSendPhone = { telegram.sendPhoneNumber(it) },
                        onSendCode = { telegram.sendCode(it) },
                        onSendPassword = { telegram.sendPassword(it) }
                    )
                } else if (showSettings) {
                    AccessibilitySettingsScreen(
                        settings = settings,
                        onUpdate = { prefs.update(it) },
                        onBack = { showSettings = false }
                    )
                } else if (currentChat != null) {
                    val chat = currentChat!!
                    LaunchedEffect(chat.id) {
                        telegram.openChat(chat.id)
                    }
                    ChatScreen(
                        chat = chat,
                        allChats = chats,
                        messages = messages,
                        settings = settings,
                        telegram = telegram,
                        soundManager = soundManager,
                        voiceHelper = voiceHelper,
                        onBack = {
                            voiceHelper.stopPlaying()
                            telegram.closeChat()
                            currentChat = null
                        },
                        onOpenCommentsChat = { commentChatId ->
                            val found = chats.firstOrNull { it.id == commentChatId }
                                ?: ChatSummary(commentChatId, "Izohlar", "", 0, 0, isPrivate = false, isChannel = false)
                            currentChat = found
                        }
                    )
                } else {
                    ChatListScreen(
                        chats = chats,
                        onOpenChat = { currentChat = it },
                        onOpenSettings = { showSettings = true }
                    )
                }
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        voiceHelper.stopPlaying()
    }
}
