package uz.ochilgram.app.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Mood
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay
import uz.ochilgram.app.audio.SoundFeedbackManager
import uz.ochilgram.app.audio.VoicePlayerAndRecorder
import uz.ochilgram.app.settings.AccessibilitySettings
import uz.ochilgram.app.settings.ProgressInterval
import uz.ochilgram.app.settings.TypingAnnounceMode
import uz.ochilgram.app.tdlib.ChatEvent
import uz.ochilgram.app.tdlib.ChatMessageItem
import uz.ochilgram.app.tdlib.ChatSummary
import uz.ochilgram.app.tdlib.TelegramManager

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun ChatScreen(
    chat: ChatSummary,
    allChats: List<ChatSummary>,
    messages: List<ChatMessageItem>,
    settings: AccessibilitySettings,
    telegram: TelegramManager,
    soundManager: SoundFeedbackManager,
    voiceHelper: VoicePlayerAndRecorder,
    onBack: () -> Unit,
    onOpenCommentsChat: (Long) -> Unit
) {
    val context = LocalContext.current
    val view = LocalView.current
    val listState = rememberLazyListState()

    var messageInput by remember { mutableStateOf("") }
    var replyToId by remember { mutableLongStateOf(0L) }
    var selectedMenuMessage by remember { mutableStateOf<ChatMessageItem?>(null) }
    var forwardTargetMessage by remember { mutableStateOf<Pair<ChatMessageItem, Boolean>?>(null) }

    var activeDownloadFileId by remember { mutableStateOf<Int?>(null) }
    var pendingAutoPlayMessageId by remember { mutableStateOf<Long?>(null) }
    var downloadStartTime by remember { mutableLongStateOf(0L) }

    val fileStates by telegram.fileStates.collectAsState()
    val playingMessageId by voiceHelper.playingMessageId.collectAsState()
    val isRecording by voiceHelper.isRecording.collectAsState()
    var recordStartMs by remember { mutableLongStateOf(0L) }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted && voiceHelper.startRecording()) {
            recordStartMs = System.currentTimeMillis()
            view.announceForAccessibility("Ovozli xabar yozish boshlandi")
        }
    }

    // Scroll to bottom when new messages arrive
    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) {
            listState.scrollToItem(messages.lastIndex)
        }
    }

    // Listen to chat events (typing announcements + send/receive sounds)
    LaunchedEffect(chat.id, settings) {
        telegram.events.collect { event ->
            when (event) {
                is ChatEvent.IncomingMessage -> {
                    if (event.chatId == chat.id) soundManager.playReceive(settings.chatSoundLevel)
                }
                is ChatEvent.OutgoingSent -> {
                    if (event.chatId == chat.id) soundManager.playSend(settings.chatSoundLevel)
                }
                is ChatEvent.ActionAnnouncement -> {
                    if (event.chatId == chat.id && settings.blindModeEnabled) {
                        val allowed = when (settings.typingAnnounceMode) {
                            TypingAnnounceMode.OFF -> false
                            TypingAnnounceMode.PRIVATE_ONLY -> chat.isPrivate
                            TypingAnnounceMode.ALL_CHATS -> true
                        }
                        if (allowed) {
                            view.announceForAccessibility(event.text)
                        }
                    }
                }
            }
        }
    }

    // Timed progress announcements (0.5s / 1s / 2s)
    LaunchedEffect(activeDownloadFileId, settings.progressInterval) {
        val fid = activeDownloadFileId ?: return@LaunchedEffect
        val intervalMs = settings.progressInterval.millis
        if (intervalMs <= 0L) return@LaunchedEffect
        while (activeDownloadFileId == fid) {
            delay(intervalMs)
            val st = fileStates[fid] ?: continue
            if (st.isCompleted) break
            view.announceForAccessibility("${st.percent}%")
        }
    }

    // Detect completion & auto-play if voice/audio
    LaunchedEffect(fileStates, activeDownloadFileId) {
        val fid = activeDownloadFileId ?: return@LaunchedEffect
        val st = fileStates[fid] ?: return@LaunchedEffect
        if (st.isCompleted) {
            activeDownloadFileId = null
            val elapsed = System.currentTimeMillis() - downloadStartTime
            val intervalMs = settings.progressInterval.millis
            if (intervalMs <= 0L || elapsed < intervalMs) {
                view.announceForAccessibility("Yuklandi")
            } else {
                view.announceForAccessibility("100%, yuklandi")
            }
            soundManager.playDone(settings.chatSoundLevel)

            val targetId = pendingAutoPlayMessageId
            pendingAutoPlayMessageId = null
            if (targetId != null) {
                messages.firstOrNull { it.id == targetId }?.localFilePath?.let { path ->
                    voiceHelper.togglePlay(targetId, path)
                }
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(chat.title) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Orqaga")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(messages, key = { it.id }) { msg ->
                    val desc = buildAccessibleMessageDescription(msg, settings, playingMessageId == msg.id)
                    val onPrimaryClick = {
                        if (msg.fileId != null) {
                            if (msg.isDownloaded && msg.localFilePath != null) {
                                voiceHelper.togglePlay(msg.id, msg.localFilePath)
                            } else {
                                downloadStartTime = System.currentTimeMillis()
                                activeDownloadFileId = msg.fileId
                                pendingAutoPlayMessageId = msg.id
                                telegram.downloadFile(msg.fileId)
                            }
                        } else if (settings.blindModeEnabled && settings.singleTapMenuForText) {
                            selectedMenuMessage = msg
                        }
                    }

                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = if (msg.isOutgoing)
                                MaterialTheme.colorScheme.primaryContainer
                            else
                                MaterialTheme.colorScheme.surfaceVariant
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .combinedClickable(
                                onClick = onPrimaryClick,
                                onLongClick = { selectedMenuMessage = msg }
                            )
                            .semantics(mergeDescendants = true) {
                                contentDescription = desc
                                customActions = buildCustomActions(
                                    msg = msg,
                                    onReply = { replyToId = msg.id },
                                    onCopy = { copyToClipboard(context, msg.text) },
                                    onForwardNormal = { forwardTargetMessage = msg to false },
                                    onForwardNoAuthor = { forwardTargetMessage = msg to true },
                                    onOpenComments = {
                                        telegram.openCommentsThread(msg.chatId, msg.id, onOpenCommentsChat)
                                    },
                                    onDelete = { telegram.deleteMessage(msg.chatId, msg.id) }
                                )
                            }
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(msg.senderName, style = MaterialTheme.typography.labelLarge)
                                Text(msg.timeText, style = MaterialTheme.typography.labelSmall)
                            }
                            if (!msg.mediaTypeLabel.isNullOrBlank()) {
                                val status = when {
                                    playingMessageId == msg.id -> "Ijro etilmoqda"
                                    msg.isDownloaded -> "Yuklangan"
                                    msg.downloadProgress in 1..99 -> "Yuklanmoqda: ${msg.downloadProgress}%"
                                    else -> "Yuklab olish uchun bosing"
                                }
                                Text(
                                    text = "${msg.mediaTypeLabel} — $status",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            if (msg.text.isNotBlank()) {
                                Spacer(Modifier.height(4.dp))
                                Text(msg.text, style = MaterialTheme.typography.bodyLarge)
                            }
                            if (!settings.blindModeEnabled || settings.showQuickForwardButton) {
                                TextButton(onClick = { forwardTargetMessage = msg to false }) {
                                    Text("Ulashish")
                                }
                            }
                            if ((!settings.blindModeEnabled || settings.showChannelCommentsButton) && msg.canGetComments) {
                                TextButton(onClick = {
                                    telegram.openCommentsThread(msg.chatId, msg.id, onOpenCommentsChat)
                                }) {
                                    Text("Izohlar (${msg.commentCount})")
                                }
                            }
                        }
                    }
                }
            }

            if (playingMessageId != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(onClick = { voiceHelper.seekRelative(-10_000) }) { Text("-10s") }
                    OutlinedButton(onClick = { voiceHelper.seekRelative(10_000) }) { Text("+10s") }
                    OutlinedButton(onClick = {
                        val sp = voiceHelper.cycleSpeed()
                        view.announceForAccessibility("Tezlik ${sp}x")
                    }) { Text("Tezlik ${voiceHelper.playbackSpeed.value}x") }
                    OutlinedButton(onClick = { voiceHelper.stopPlaying() }) { Text("To‘xtatish") }
                }
            }

            if (replyToId != 0L) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Xabarga javob yozilmoqda", style = MaterialTheme.typography.labelMedium)
                    TextButton(onClick = { replyToId = 0L }) { Text("Bekor qilish") }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (!settings.blindModeEnabled || settings.showEmojiButton) {
                    IconButton(onClick = { /* Emodzi paneli keyingi bosqichda */ }) {
                        Icon(Icons.Default.Mood, contentDescription = "Emodzi")
                    }
                }
                if (!settings.blindModeEnabled || settings.showAttachButton) {
                    IconButton(onClick = { /* Fayl tanlash keyingi bosqichda */ }) {
                        Icon(Icons.Default.AttachFile, contentDescription = "Fayl biriktirish")
                    }
                }
                OutlinedTextField(
                    value = messageInput,
                    onValueChange = { messageInput = it },
                    placeholder = { Text("Xabar yozing...") },
                    modifier = Modifier.weight(1f),
                    maxLines = 4
                )
                if (messageInput.isNotBlank()) {
                    IconButton(onClick = {
                        telegram.sendTextMessage(chat.id, messageInput, replyToId)
                        messageInput = ""
                        replyToId = 0L
                    }) {
                        Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Yuborish")
                    }
                } else {
                    IconButton(onClick = {
                        if (isRecording) {
                            val file = voiceHelper.stopRecording()
                            val secs = ((System.currentTimeMillis() - recordStartMs) / 1000L).toInt().coerceAtLeast(1)
                            if (file != null) {
                                telegram.sendVoiceMessage(chat.id, file.absolutePath, secs)
                                view.announceForAccessibility("Ovozli xabar yuborildi")
                            }
                        } else {
                            val hasPerm = ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.RECORD_AUDIO
                            ) == PackageManager.PERMISSION_GRANTED
                            if (hasPerm) {
                                if (voiceHelper.startRecording()) {
                                    recordStartMs = System.currentTimeMillis()
                                    view.announceForAccessibility("Ovozli xabar yozish boshlandi")
                                }
                            } else {
                                micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            }
                        }
                    }) {
                        Icon(
                            imageVector = if (isRecording) Icons.Default.Stop else Icons.Default.Mic,
                            contentDescription = if (isRecording) "Ovoz yozishni to‘xtatib yuborish" else "Ovozli xabar yozish"
                        )
                    }
                }
            }
        }
    }

    selectedMenuMessage?.let { msg ->
        AlertDialog(
            onDismissRequest = { selectedMenuMessage = null },
            title = { Text("Xabar amallari") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Button(
                        onClick = {
                            replyToId = msg.id
                            selectedMenuMessage = null
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Javob berish") }

                    if (msg.text.isNotBlank()) {
                        OutlinedButton(
                            onClick = {
                                copyToClipboard(context, msg.text)
                                selectedMenuMessage = null
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Nusxa olish") }
                    }

                    OutlinedButton(
                        onClick = {
                            forwardTargetMessage = msg to false
                            selectedMenuMessage = null
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Yo‘naltirish") }

                    OutlinedButton(
                        onClick = {
                            forwardTargetMessage = msg to true
                            selectedMenuMessage = null
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Muallifsiz yo‘naltirish (Без автора)") }

                    if (msg.canGetComments) {
                        OutlinedButton(
                            onClick = {
                                selectedMenuMessage = null
                                telegram.openCommentsThread(msg.chatId, msg.id, onOpenCommentsChat)
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Izohlarni ko‘rish (${msg.commentCount})") }
                    }

                    if (msg.canBeDeleted) {
                        OutlinedButton(
                            onClick = {
                                telegram.deleteMessage(msg.chatId, msg.id)
                                selectedMenuMessage = null
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("O‘chirish") }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { selectedMenuMessage = null }) { Text("Yopish") }
            }
        )
    }

    forwardTargetMessage?.let { (msg, withoutAuthor) ->
        AlertDialog(
            onDismissRequest = { forwardTargetMessage = null },
            title = { Text(if (withoutAuthor) "Muallifsiz qayerga yuborilsin?" else "Qayerga yo‘naltirilsin?") },
            text = {
                LazyColumn(modifier = Modifier.height(300.dp)) {
                    items(allChats, key = { it.id }) { target ->
                        TextButton(
                            onClick = {
                                telegram.forwardMessage(msg.chatId, msg.id, target.id, withoutAuthor)
                                forwardTargetMessage = null
                                view.announceForAccessibility("${target.title} chatiga yuborildi")
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(target.title)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { forwardTargetMessage = null }) { Text("Bekor qilish") }
            }
        )
    }
}

private fun buildAccessibleMessageDescription(
    msg: ChatMessageItem,
    settings: AccessibilitySettings,
    isPlaying: Boolean
): String {
    val parts = mutableListOf<String>()
    val bodyParts = mutableListOf<String>()
    if (!msg.mediaTypeLabel.isNullOrBlank()) {
        val status = if (isPlaying) "ijro etilmoqda" else if (msg.isDownloaded) "yuklangan" else "yuklab olish uchun bosing"
        bodyParts.add("${msg.mediaTypeLabel}, $status")
    }
    if (msg.text.isNotBlank()) bodyParts.add(msg.text)
    val body = bodyParts.joinToString(". ")

    if (settings.readOrderSenderFirst) {
        if (settings.readSender) parts.add(msg.senderName)
        if (body.isNotBlank()) parts.add(body)
    } else {
        if (body.isNotBlank()) parts.add(body)
        if (settings.readSender) parts.add(msg.senderName)
    }
    if (settings.readTime) parts.add(msg.timeText)
    if (settings.readReactions && !msg.reactionSummary.isNullOrBlank()) {
        parts.add("Reaksiyalar: ${msg.reactionSummary}")
    }
    return parts.joinToString(". ")
}

private fun buildCustomActions(
    msg: ChatMessageItem,
    onReply: () -> Unit,
    onCopy: () -> Unit,
    onForwardNormal: () -> Unit,
    onForwardNoAuthor: () -> Unit,
    onOpenComments: () -> Unit,
    onDelete: () -> Unit
): List<CustomAccessibilityAction> {
    val list = mutableListOf(
        CustomAccessibilityAction("Javob berish") { onReply(); true },
        CustomAccessibilityAction("Yo‘naltirish") { onForwardNormal(); true },
        CustomAccessibilityAction("Muallifsiz yo‘naltirish") { onForwardNoAuthor(); true }
    )
    if (msg.text.isNotBlank()) {
        list.add(CustomAccessibilityAction("Nusxa olish") { onCopy(); true })
    }
    if (msg.canGetComments) {
        list.add(CustomAccessibilityAction("Izohlarni ko‘rish (${msg.commentCount})") { onOpenComments(); true })
    }
    if (msg.canBeDeleted) {
        list.add(CustomAccessibilityAction("O‘chirish") { onDelete(); true })
    }
    return list
}

private fun copyToClipboard(context: Context, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText("Ochilgram", text))
}
