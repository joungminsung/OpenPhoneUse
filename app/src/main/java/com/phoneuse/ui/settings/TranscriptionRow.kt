package com.phoneuse.ui.settings

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.phoneuse.app.SettingsStore
import com.phoneuse.i18n.tr
import com.phoneuse.ui.theme.BodyText
import com.phoneuse.ui.theme.PuDialog
import com.phoneuse.voice.SttEndpoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun TranscriptionRow(settings: SettingsStore) {
    val enabled by settings.externalStt.collectAsState(false)
    var open by remember { mutableStateOf(false) }
    val title = tr("Speech recognition", "음성 인식")
    NavRow(null, title, if (enabled) tr("External API", "외부 API") else tr("System", "시스템"),
        onClick = { open = true }, anchor = "voice.stt")
    if (!open) return

    val scope = rememberCoroutineScope()
    var loading by remember { mutableStateOf(true) }
    var saving by remember { mutableStateOf(false) }
    var external by remember { mutableStateOf(false) }
    var url by remember { mutableStateOf("") }
    var model by remember { mutableStateOf("whisper-1") }
    var key by remember { mutableStateOf("") }
    var error by remember { mutableStateOf(false) }
    LaunchedEffect(settings) {
        try {
            settings.sttEndpoint()?.let {
                external = true
                url = it.url
                model = it.model
                key = it.key
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            error = true
        }
        loading = false
    }
    val valid = SttEndpoint.valid(url.trim(), model.trim(), key.trim())
    PuDialog(
        title, { if (!saving) open = false }, tr("Save", "저장"),
        onConfirm = {
            saving = true
            val value = if (external) SttEndpoint(url.trim(), model.trim(), key.trim()) else null
            scope.launch {
                try {
                    settings.setSttEndpoint(value)
                    open = false
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    error = true
                } finally {
                    saving = false
                }
            }
        },
        confirmEnabled = !loading && !saving && (!external || valid),
    ) {
        BodyText(tr("Use an external transcription API", "외부 음성 인식 API 사용"))
        Switch(external, { external = it }, enabled = !loading && !saving)
        if (external) {
            BodyText(tr(
                "Voice input, including side-button dictation, sends recordings to this server. Use a trusted OpenAI-compatible HTTPS endpoint. The assistant can run the returned text immediately.",
                "측면 버튼을 포함한 음성 입력 시 녹음이 이 서버로 전송돼요. 신뢰하는 OpenAI 호환 HTTPS 주소를 입력하세요. 어시스턴트는 서버가 반환한 문장을 바로 실행할 수 있어요.",
            ))
            OutlinedTextField(url, { if (it != url) key = ""; url = it }, Modifier.fillMaxWidth(),
                enabled = !saving, singleLine = true, label = { Text(tr("Full HTTPS URL", "HTTPS 전체 주소")) },
                placeholder = { Text("https://…/v1/audio/transcriptions") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
            OutlinedTextField(model, { model = it }, Modifier.fillMaxWidth(), enabled = !saving,
                singleLine = true, label = { Text(tr("Model", "모델")) })
            OutlinedTextField(key, { key = it }, Modifier.fillMaxWidth(), enabled = !saving,
                singleLine = true, label = { Text(tr("API key (optional)", "API 키 (선택)")) },
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
        } else if (!loading) {
            BodyText(tr("Saving uses system recognition and removes the external settings.",
                "저장하면 시스템 음성 인식을 사용하고 외부 서버 설정을 삭제해요."))
        }
        if (error) BodyText(tr("Couldn't access voice settings. Please try again.", "음성 설정을 열거나 저장할 수 없어요. 다시 시도해 주세요."))
    }
}
