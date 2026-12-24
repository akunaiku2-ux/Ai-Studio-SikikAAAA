package app.aistudio.mobile.rustbridge

import app.aistudio.mobile.contract.AuthContext
import app.aistudio.mobile.contract.Citation
import app.aistudio.mobile.contract.Content
import app.aistudio.mobile.contract.CoreError
import app.aistudio.mobile.contract.CoreGateway
import app.aistudio.mobile.contract.DriveFileMeta
import app.aistudio.mobile.contract.GenerateRequest
import app.aistudio.mobile.contract.GenerateResult
import app.aistudio.mobile.contract.LiveChannel
import app.aistudio.mobile.contract.LiveConfig
import app.aistudio.mobile.contract.MarkdownStream
import app.aistudio.mobile.contract.MediaEvent
import app.aistudio.mobile.contract.MediaRequest
import app.aistudio.mobile.contract.MediaResolution
import app.aistudio.mobile.contract.ModelInfo
import app.aistudio.mobile.contract.Part
import app.aistudio.mobile.contract.StreamEvent
import app.aistudio.mobile.contract.StudioPrompt
import app.aistudio.mobile.contract.TokenCount
import app.aistudio.mobile.contract.UploadEvent
import app.aistudio.mobile.contract.UsageInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64

internal class JvmCoreGateway : CoreGateway {

    override fun streamGenerate(auth: AuthContext, req: GenerateRequest): Flow<StreamEvent> = flow {
        val apiKey = requireApiKey(auth)
        val modelPath = normalizeModelPath(req.model)
        val url = "$GEMINI_BASE_URL/v1beta/$modelPath:streamGenerateContent?alt=sse"
        val body = buildGenerateBody(req).toString()
        val conn = openConnection(url, "POST", apiKeyHeader = apiKey, contentType = "application/json")
        val partialText = StringBuilder()
        try {
            conn.doOutput = true
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            if (code !in 200..299) {
                throw mapHttpError(code, readErrorBody(conn), conn.getHeaderField("Retry-After"))
            }
            val seenCitations = HashSet<String>()
            var finished = false
            BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { reader ->
                val dataBuf = StringBuilder()
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val line = reader.readLine() ?: break
                    if (line.startsWith("data:")) {
                        val payload = line.removePrefix("data:").trimStart()
                        if (dataBuf.isNotEmpty()) dataBuf.append('\n')
                        dataBuf.append(payload)
                    } else if (line.isBlank() && dataBuf.isNotEmpty()) {
                        val chunk = dataBuf.toString().trim()
                        dataBuf.clear()
                        if (chunk == "[DONE]") break
                        val events = parseStreamChunk(chunk, seenCitations, partialText)
                        for (ev in events) {
                            if (ev is StreamEvent.Finished) finished = true
                            emit(ev)
                        }
                    }
                }
                if (dataBuf.isNotEmpty()) {
                    val chunk = dataBuf.toString().trim()
                    if (chunk != "[DONE]") {
                        for (ev in parseStreamChunk(chunk, seenCitations, partialText)) {
                            if (ev is StreamEvent.Finished) finished = true
                            emit(ev)
                        }
                    }
                }
            }
            if (!finished) {
                emit(StreamEvent.Finished("STOP"))
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: CoreError) {
            throw e
        } catch (_: SocketTimeoutException) {
            throw CoreError.Timeout()
        } catch (e: Exception) {
            throw CoreError.Network(e.message ?: "network error")
        } finally {
            conn.disconnect()
        }
    }.flowOn(Dispatchers.IO)

    override suspend fun generate(auth: AuthContext, req: GenerateRequest): GenerateResult =
        withContext(Dispatchers.IO) {
            val apiKey = requireApiKey(auth)
            val modelPath = normalizeModelPath(req.model)
            val url = "$GEMINI_BASE_URL/v1beta/$modelPath:generateContent"
            val json = executeJson(url, "POST", apiKeyHeader = apiKey, body = buildGenerateBody(req).toString())
            parseGenerateResponse(json)
        }

    override suspend fun countTokens(auth: AuthContext, req: GenerateRequest): TokenCount =
        withContext(Dispatchers.IO) {
            val apiKey = requireApiKey(auth)
            val modelPath = normalizeModelPath(req.model)
            val url = "$GEMINI_BASE_URL/v1beta/$modelPath:countTokens"
            val payload = JSONObject().put("contents", buildContentsArray(req.contents))
            req.systemInstruction?.takeIf { it.isNotBlank() }?.let { sys ->
                payload.put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", sys))))
            }
            val json = executeJson(url, "POST", apiKeyHeader = apiKey, body = payload.toString())
            TokenCount(json.optInt("totalTokens", 0))
        }

    override fun estimateTokensLocal(text: String): Int =
        JvmCryptoAndTokens.estimateTokensLocal(text)

    override suspend fun listModels(auth: AuthContext): List<ModelInfo> =
        withContext(Dispatchers.IO) {
            val apiKey = requireApiKey(auth)
            val models = mutableListOf<ModelInfo>()
            var pageToken: String? = null
            do {
                val query = buildString {
                    append("pageSize=100")
                    if (!pageToken.isNullOrBlank()) {
                        append("&pageToken=").append(encodeQuery(pageToken))
                    }
                }
                val json = executeJson("$GEMINI_BASE_URL/v1beta/models?$query", "GET", apiKeyHeader = apiKey)
                val arr = json.optJSONArray("models") ?: JSONArray()
                for (i in 0 until arr.length()) {
                    val m = arr.optJSONObject(i) ?: continue
                    val fullName = m.optString("name", "")
                    val id = fullName.removePrefix("models/").trim()
                    if (id.isEmpty()) continue
                    val methods = mutableSetOf<String>()
                    m.optJSONArray("supportedGenerationMethods")?.let { sm ->
                        for (j in 0 until sm.length()) methods.add(sm.optString(j, ""))
                    }
                    val lower = id.lowercase()
                    val isMedia = lower.contains("imagen") || lower.contains("veo") || lower.contains("image") || lower.contains("tts") || lower.contains("lyria")
                    val supportsLive = methods.contains("bidiGenerateContent") || lower.contains("live")
                    val supportsThinking = m.optBoolean("thinking", false) || lower.contains("2.5") || lower.contains("gemini-3") || lower.contains("thinking")
                    models.add(
                        ModelInfo(
                            id = id,
                            displayName = m.optString("displayName", id).ifBlank { id },
                            description = m.optString("description", "").takeIf { it.isNotBlank() },
                            inputTokenLimit = if (m.has("inputTokenLimit")) m.optInt("inputTokenLimit") else null,
                            outputTokenLimit = if (m.has("outputTokenLimit")) m.optInt("outputTokenLimit") else null,
                            supportsThinking = supportsThinking,
                            supportsMultimodal = !isMedia,
                            isMedia = isMedia,
                            isFast = lower.contains("flash"),
                            supportsThinkingLevels = supportsThinking && lower.contains("gemini-3"),
                            supportsThinkingBudget = supportsThinking && (lower.contains("2.5") || lower.contains("2.0")),
                            supportsTools = !isMedia,
                            supportsMediaResolution = lower.contains("gemini-3"),
                            supportsSafetySettings = !isMedia,
                            supportsLive = supportsLive,
                        ),
                    )
                }
                pageToken = json.optString("nextPageToken", "").takeIf { it.isNotBlank() }
            } while (pageToken != null)
            models
        }

    override fun uploadFile(
        auth: AuthContext,
        localPath: String,
        mimeType: String,
        displayName: String,
    ): Flow<UploadEvent> = flow {
        val apiKey = requireApiKey(auth)
        val file = File(localPath)
        if (!file.isFile) throw CoreError.BadRequest("file not found: $displayName")
        val totalBytes = file.length()
        emit(UploadEvent.Progress(0L, totalBytes))
        val initConn = openConnection(
            "$GEMINI_BASE_URL/upload/v1beta/files",
            "POST",
            apiKeyHeader = apiKey,
            contentType = "application/json",
        )
        val uploadUrl = try {
            initConn.setRequestProperty("X-Goog-Upload-Protocol", "resumable")
            initConn.setRequestProperty("X-Goog-Upload-Command", "start")
            initConn.setRequestProperty("X-Goog-Upload-Header-Content-Length", totalBytes.toString())
            initConn.setRequestProperty("X-Goog-Upload-Header-Content-Type", mimeType)
            initConn.doOutput = true
            val meta = JSONObject().put("file", JSONObject().put("display_name", displayName)).toString()
            initConn.outputStream.use { it.write(meta.toByteArray(Charsets.UTF_8)) }
            val code = initConn.responseCode
            if (code !in 200..299) {
                throw mapHttpError(code, readErrorBody(initConn), initConn.getHeaderField("Retry-After"))
            }
            initConn.getHeaderField("X-Goog-Upload-URL")
                ?: throw CoreError.Parse("missing X-Goog-Upload-URL header")
        } finally {
            initConn.disconnect()
        }

        val uploadConn = openConnection(uploadUrl, "POST", contentType = mimeType)
        try {
            uploadConn.setRequestProperty("X-Goog-Upload-Offset", "0")
            uploadConn.setRequestProperty("X-Goog-Upload-Command", "upload, finalize")
            uploadConn.setFixedLengthStreamingMode(totalBytes)
            uploadConn.doOutput = true
            var sent = 0L
            file.inputStream().use { input ->
                uploadConn.outputStream.use { output ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buf)
                        if (n <= 0) break
                        output.write(buf, 0, n)
                        sent += n
                        emit(UploadEvent.Progress(sent, totalBytes))
                    }
                }
            }
            val code = uploadConn.responseCode
            val text = if (code in 200..299) {
                uploadConn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            } else {
                throw mapHttpError(code, readErrorBody(uploadConn), uploadConn.getHeaderField("Retry-After"))
            }
            val fileObj = JSONObject(text).optJSONObject("file")
                ?: throw CoreError.Parse("missing file object in upload response")
            val uri = fileObj.optString("uri", "")
            val returnedMime = fileObj.optString("mimeType", mimeType)
            val name = fileObj.optString("name", displayName)
            emit(UploadEvent.Done(uri, returnedMime, name))
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: CoreError) {
            throw e
        } catch (e: Exception) {
            throw CoreError.Network(e.message ?: "upload failed")
        } finally {
            uploadConn.disconnect()
        }
    }.flowOn(Dispatchers.IO)

    override suspend fun liveConnect(auth: AuthContext, config: LiveConfig): LiveChannel {
        throw CoreError.Internal(
            "Live WebSocket sessions require the Rust native core (libaistudio_core.so), which is unavailable in this build environment.",
        )
    }

    override fun generateMedia(auth: AuthContext, req: MediaRequest): Flow<MediaEvent> = flow {
        val apiKey = requireApiKey(auth)
        emit(MediaEvent.Progress(0.15f))
        when (req) {
            is MediaRequest.Image -> {
                val lower = req.model.lowercase()
                val modelPath = normalizeModelPath(req.model)
                if (lower.startsWith("imagen")) {
                    val body = JSONObject()
                        .put("instances", JSONArray().put(JSONObject().put("prompt", req.prompt)))
                        .put(
                            "parameters",
                            JSONObject()
                                .put("sampleCount", req.count.coerceIn(1, 4))
                                .put("aspectRatio", req.aspectRatio),
                        )
                    val json = executeJson("$GEMINI_BASE_URL/v1beta/$modelPath:predict", "POST", apiKeyHeader = apiKey, body = body.toString())
                    val preds = json.optJSONArray("predictions") ?: JSONArray()
                    if (preds.length() == 0) throw CoreError.Parse("no image returned")
                    for (i in 0 until preds.length()) {
                        val p = preds.optJSONObject(i) ?: continue
                        val b64 = p.optString("bytesBase64Encoded", "")
                        if (b64.isNotEmpty()) {
                            val mime = p.optString("mimeType", "image/png")
                            emit(MediaEvent.Result(mime, Base64.getDecoder().decode(b64)))
                        }
                    }
                } else {
                    val body = JSONObject()
                        .put("contents", JSONArray().put(JSONObject().put("parts", JSONArray().put(JSONObject().put("text", req.prompt)))))
                        .put(
                            "generationConfig",
                            JSONObject()
                                .put("responseModalities", JSONArray().put("IMAGE").put("TEXT"))
                                .put("imageConfig", JSONObject().put("aspectRatio", req.aspectRatio)),
                        )
                    val json = executeJson("$GEMINI_BASE_URL/v1beta/$modelPath:generateContent", "POST", apiKeyHeader = apiKey, body = body.toString())
                    val result = parseGenerateResponse(json)
                    var emitted = false
                    for (c in result.contents) {
                        for (p in c.parts) {
                            if (p is Part.InlineData && p.mimeType.startsWith("image/")) {
                                emit(MediaEvent.Result(p.mimeType, Base64.getDecoder().decode(p.base64)))
                                emitted = true
                            }
                        }
                    }
                    if (!emitted) throw CoreError.Parse("model response contained no image data")
                }
            }
            is MediaRequest.Speech -> {
                val modelPath = normalizeModelPath(req.model)
                val speechConfig = JSONObject()
                if (req.voices.size <= 1) {
                    val voiceName = req.voices.firstOrNull()?.second ?: "Puck"
                    speechConfig.put("voiceConfig", JSONObject().put("prebuiltVoiceConfig", JSONObject().put("voiceName", voiceName)))
                } else {
                    val speakers = JSONArray()
                    for ((speaker, voice) in req.voices) {
                        speakers.put(
                            JSONObject()
                                .put("speaker", speaker)
                                .put("voiceConfig", JSONObject().put("prebuiltVoiceConfig", JSONObject().put("voiceName", voice))),
                        )
                    }
                    speechConfig.put("multiSpeakerVoiceConfig", JSONObject().put("speakerVoiceConfigs", speakers))
                }
                val body = JSONObject()
                    .put("contents", JSONArray().put(JSONObject().put("parts", JSONArray().put(JSONObject().put("text", req.text)))))
                    .put(
                        "generationConfig",
                        JSONObject()
                            .put("responseModalities", JSONArray().put("AUDIO"))
                            .put("speechConfig", speechConfig),
                    )
                val json = executeJson("$GEMINI_BASE_URL/v1beta/$modelPath:generateContent", "POST", apiKeyHeader = apiKey, body = body.toString())
                val result = parseGenerateResponse(json)
                val audioPart = result.contents.flatMap { it.parts }.filterIsInstance<Part.InlineData>().firstOrNull()
                    ?: throw CoreError.Parse("model response contained no audio data")
                val raw = Base64.getDecoder().decode(audioPart.base64)
                val (mime, bytes) = if (audioPart.mimeType.lowercase().contains("pcm")) {
                    "audio/wav" to wrapPcmAsWav(raw, 24_000, 1, 16)
                } else {
                    audioPart.mimeType to raw
                }
                emit(MediaEvent.Result(mime, bytes))
            }
            is MediaRequest.Video -> {
                throw CoreError.Internal(
                    "Video generation polling requires the Rust native core (libaistudio_core.so), which is unavailable in this build environment.",
                )
            }
            is MediaRequest.Music -> {
                throw CoreError.Internal(
                    "Music streaming requires the Rust native core (libaistudio_core.so), which is unavailable in this build environment.",
                )
            }
        }
        emit(MediaEvent.Progress(1.0f))
    }.flowOn(Dispatchers.IO)

    override suspend fun driveFindStudioFolder(auth: AuthContext): String? =
        withContext(Dispatchers.IO) {
            val token = requireDriveToken(auth)
            val q = "name = 'Google AI Studio' and mimeType = 'application/vnd.google-apps.folder' and trashed = false"
            val url = "$DRIVE_BASE_URL/drive/v3/files?q=${encodeQuery(q)}&fields=${encodeQuery("files(id,name)")}&pageSize=1&spaces=drive"
            val json = executeJson(url, "GET", bearerToken = token)
            val files = json.optJSONArray("files") ?: return@withContext null
            if (files.length() == 0) null else files.optJSONObject(0)?.optString("id")?.takeIf { it.isNotBlank() }
        }

    override suspend fun driveList(
        auth: AuthContext,
        folderId: String,
        pageToken: String?,
    ): Pair<List<DriveFileMeta>, String?> = withContext(Dispatchers.IO) {
        val token = requireDriveToken(auth)
        val escaped = folderId.replace("\\", "\\\\").replace("'", "\\'")
        val q = "'$escaped' in parents and trashed = false and (mimeType = '$PROMPT_MIME' or mimeType = 'application/json')"
        val url = buildString {
            append("$DRIVE_BASE_URL/drive/v3/files?q=").append(encodeQuery(q))
            append("&fields=").append(encodeQuery("nextPageToken,files(id,name,modifiedTime,mimeType)"))
            append("&orderBy=").append(encodeQuery("modifiedTime desc"))
            append("&pageSize=100&spaces=drive")
            if (!pageToken.isNullOrBlank()) append("&pageToken=").append(encodeQuery(pageToken))
        }
        val json = executeJson(url, "GET", bearerToken = token)
        val arr = json.optJSONArray("files") ?: JSONArray()
        val files = buildList {
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                add(
                    DriveFileMeta(
                        id = item.optString("id", ""),
                        name = item.optString("name", ""),
                        modifiedTimeIso = item.optString("modifiedTime", ""),
                        mimeType = item.optString("mimeType", "application/json"),
                    ),
                )
            }
        }
        val next = json.optString("nextPageToken", "").takeIf { it.isNotBlank() }
        files to next
    }

    override suspend fun driveReadPrompt(auth: AuthContext, fileId: String): StudioPrompt =
        withContext(Dispatchers.IO) {
            val token = requireDriveToken(auth)
            val url = "$DRIVE_BASE_URL/drive/v3/files/${encodeQuery(fileId)}?alt=media"
            val text = executeText(url, "GET", bearerToken = token)
            JvmPromptJson.parse(text)
        }

    override suspend fun driveWritePrompt(
        auth: AuthContext,
        fileId: String?,
        folderId: String,
        name: String,
        prompt: StudioPrompt,
    ): DriveFileMeta = withContext(Dispatchers.IO) {
        val token = requireDriveToken(auth)
        val contentJson = JvmPromptJson.serialize(prompt)
        val boundary = "----AiStudioMobileBoundary${System.nanoTime()}"
        val metadata = JSONObject().apply {
            put("name", name)
            if (fileId == null) {
                put("parents", JSONArray().put(folderId))
                put("mimeType", PROMPT_MIME)
            }
        }.toString()
        val body = buildString {
            append("--").append(boundary).append("\r\n")
            append("Content-Type: application/json; charset=UTF-8\r\n\r\n")
            append(metadata).append("\r\n")
            append("--").append(boundary).append("\r\n")
            append("Content-Type: application/json; charset=UTF-8\r\n\r\n")
            append(contentJson).append("\r\n")
            append("--").append(boundary).append("--\r\n")
        }
        val url = if (fileId == null) {
            "$DRIVE_BASE_URL/upload/drive/v3/files?uploadType=multipart&fields=id,name,modifiedTime,mimeType"
        } else {
            "$DRIVE_BASE_URL/upload/drive/v3/files/${encodeQuery(fileId)}?uploadType=multipart&fields=id,name,modifiedTime,mimeType"
        }
        val method = if (fileId == null) "POST" else "PATCH"
        val json = executeJson(
            url,
            method,
            bearerToken = token,
            contentType = "multipart/related; boundary=$boundary",
            body = body,
        )
        DriveFileMeta(
            id = json.optString("id", fileId ?: ""),
            name = json.optString("name", name),
            modifiedTimeIso = json.optString("modifiedTime", ""),
            mimeType = json.optString("mimeType", PROMPT_MIME),
        )
    }

    override suspend fun driveRename(auth: AuthContext, fileId: String, newName: String) {
        withContext(Dispatchers.IO) {
            val token = requireDriveToken(auth)
            val url = "$DRIVE_BASE_URL/drive/v3/files/${encodeQuery(fileId)}"
            executeJson(url, "PATCH", bearerToken = token, body = JSONObject().put("name", newName).toString())
        }
    }

    override suspend fun driveDelete(auth: AuthContext, fileId: String) {
        withContext(Dispatchers.IO) {
            val token = requireDriveToken(auth)
            val url = "$DRIVE_BASE_URL/drive/v3/files/${encodeQuery(fileId)}"
            val conn = openConnection(url, "DELETE", bearerToken = token)
            try {
                val code = conn.responseCode
                if (code !in 200..299 && code != 204) {
                    throw mapHttpError(code, readErrorBody(conn), conn.getHeaderField("Retry-After"))
                }
            } finally {
                conn.disconnect()
            }
        }
    }

    override fun parsePromptJson(json: String): StudioPrompt = JvmPromptJson.parse(json)

    override fun serializePromptJson(prompt: StudioPrompt): String = JvmPromptJson.serialize(prompt)

    override fun newMarkdownStream(): MarkdownStream = JvmMarkdownStream()

    override fun encrypt(masterKey: ByteArray, plain: ByteArray): ByteArray =
        JvmCryptoAndTokens.encrypt(masterKey, plain)

    override fun decrypt(masterKey: ByteArray, sealed: ByteArray): ByteArray =
        JvmCryptoAndTokens.decrypt(masterKey, sealed)

    override fun sha256Hex(data: ByteArray): String =
        JvmCryptoAndTokens.sha256Hex(data)

    private fun buildGenerateBody(req: GenerateRequest): JSONObject {
        val body = JSONObject()
        body.put("contents", buildContentsArray(req.contents))
        req.systemInstruction?.takeIf { it.isNotBlank() }?.let { sys ->
            body.put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", sys))))
        }
        val genConfig = JSONObject()
        req.settings.temperature?.let { genConfig.put("temperature", it) }
        req.settings.topP?.let { genConfig.put("topP", it) }
        req.settings.topK?.let { genConfig.put("topK", it) }
        req.settings.maxOutputTokens?.let { genConfig.put("maxOutputTokens", it) }
        if (req.settings.stopSequences.isNotEmpty()) {
            genConfig.put("stopSequences", JSONArray(req.settings.stopSequences))
        }
        req.settings.responseMimeType?.let { genConfig.put("responseMimeType", it) }
        req.settings.responseSchemaJson?.takeIf { it.isNotBlank() }?.let { schemaStr ->
            runCatching { JSONObject(schemaStr) }.getOrNull()?.let { genConfig.put("responseSchema", it) }
        }
        if (req.settings.mediaResolution != MediaResolution.UNSPECIFIED) {
            genConfig.put("mediaResolution", "MEDIA_RESOLUTION_${req.settings.mediaResolution.name}")
        }
        req.settings.thinking?.let { tc ->
            val tcObj = JSONObject().put("includeThoughts", tc.includeThoughts)
            tc.budgetTokens?.let { tcObj.put("thinkingBudget", it) }
            tc.level?.let { tcObj.put("thinkingLevel", it.name) }
            genConfig.put("thinkingConfig", tcObj)
        }
        if (genConfig.length() > 0) body.put("generationConfig", genConfig)

        if (req.settings.safety.isNotEmpty()) {
            val safetyArr = JSONArray()
            for (s in req.settings.safety) {
                safetyArr.put(JSONObject().put("category", s.category).put("threshold", s.threshold))
            }
            body.put("safetySettings", safetyArr)
        }

        val toolsArr = JSONArray()
        if (req.tools.googleSearch) toolsArr.put(JSONObject().put("googleSearch", JSONObject()))
        if (req.tools.googleMaps) toolsArr.put(JSONObject().put("googleMaps", JSONObject()))
        if (req.tools.urlContext) toolsArr.put(JSONObject().put("urlContext", JSONObject()))
        if (req.tools.codeExecution) toolsArr.put(JSONObject().put("codeExecution", JSONObject()))
        req.tools.functionDeclarationsJson?.takeIf { it.isNotBlank() }?.let { fnJson ->
            runCatching { JSONArray(fnJson) }.getOrNull()?.let {
                toolsArr.put(JSONObject().put("functionDeclarations", it))
            }
        }
        if (toolsArr.length() > 0) body.put("tools", toolsArr)
        return body
    }

    private fun buildContentsArray(contents: List<Content>): JSONArray {
        val arr = JSONArray()
        for (c in contents) {
            val parts = JSONArray()
            for (p in c.parts) parts.put(JvmPromptJson.serializePart(p))
            arr.put(JSONObject().put("role", c.role).put("parts", parts))
        }
        return arr
    }

    private fun parseStreamChunk(
        rawJson: String,
        seenCitations: MutableSet<String>,
        partialText: StringBuilder,
    ): List<StreamEvent> {
        val events = mutableListOf<StreamEvent>()
        val obj = runCatching { JSONObject(rawJson) }.getOrNull() ?: return events
        obj.optJSONObject("error")?.let { err ->
            val msg = err.optString("message", "API error")
            val code = err.optInt("code", 500)
            throw mapHttpError(code, msg, null)
        }
        val candidates = obj.optJSONArray("candidates")
        if (candidates != null && candidates.length() > 0) {
            val cand = candidates.optJSONObject(0)
            val contentParts = cand?.optJSONObject("content")?.optJSONArray("parts")
            if (contentParts != null) {
                for (i in 0 until contentParts.length()) {
                    val pObj = contentParts.optJSONObject(i) ?: continue
                    when (val part = JvmPromptJson.parsePart(pObj)) {
                        is Part.Text -> if (part.text.isNotEmpty()) {
                            if (part.isThought) {
                                events.add(StreamEvent.ThoughtDelta(part.text))
                            } else {
                                partialText.append(part.text)
                                events.add(StreamEvent.TextDelta(part.text))
                            }
                        }
                        is Part.FunctionCall -> events.add(StreamEvent.Call(part.name, part.argsJson))
                        else -> Unit
                    }
                }
            }
            val citations = extractCitations(cand?.optJSONObject("groundingMetadata"))
                .filter { seenCitations.add("${it.kind}|${it.uri}") }
            if (citations.isNotEmpty()) events.add(StreamEvent.Grounding(citations))
            cand?.optString("finishReason", "")?.takeIf { it.isNotBlank() }?.let {
                events.add(StreamEvent.Finished(it))
            }
        }
        obj.optJSONObject("usageMetadata")?.let { u ->
            events.add(StreamEvent.Usage(parseUsage(u)))
        }
        return events
    }

    private fun parseGenerateResponse(json: JSONObject): GenerateResult {
        json.optJSONObject("error")?.let { err ->
            throw mapHttpError(err.optInt("code", 500), err.optString("message", "API error"), null)
        }
        val contents = mutableListOf<Content>()
        val citations = mutableListOf<Citation>()
        val candidates = json.optJSONArray("candidates")
        if (candidates != null && candidates.length() > 0) {
            val cand = candidates.optJSONObject(0)
            val content = cand?.optJSONObject("content")
            if (content != null) {
                val role = content.optString("role", "model")
                val parts = mutableListOf<Part>()
                content.optJSONArray("parts")?.let { pArr ->
                    for (i in 0 until pArr.length()) {
                        JvmPromptJson.parsePart(pArr.optJSONObject(i) ?: continue)?.let { parts.add(it) }
                    }
                }
                contents.add(Content(role, parts))
            }
            citations.addAll(extractCitations(cand?.optJSONObject("groundingMetadata")))
        }
        val usage = json.optJSONObject("usageMetadata")?.let { parseUsage(it) }
        return GenerateResult(contents = contents, usage = usage, citations = citations, interactionId = null)
    }

    private fun parseUsage(u: JSONObject): UsageInfo = UsageInfo(
        promptTokens = u.optInt("promptTokenCount", 0),
        outputTokens = u.optInt("candidatesTokenCount", 0),
        thoughtTokens = u.optInt("thoughtsTokenCount", 0),
        totalTokens = u.optInt("totalTokenCount", 0),
    )

    private fun extractCitations(meta: JSONObject?): List<Citation> {
        if (meta == null) return emptyList()
        val list = mutableListOf<Citation>()
        val chunks = meta.optJSONArray("groundingChunks") ?: return list
        for (i in 0 until chunks.length()) {
            val c = chunks.optJSONObject(i) ?: continue
            c.optJSONObject("web")?.let { w ->
                val uri = w.optString("uri", "")
                if (uri.isNotEmpty()) list.add(Citation(w.optString("title").takeIf { it.isNotBlank() }, uri, "search"))
            }
            c.optJSONObject("maps")?.let { m ->
                val uri = m.optString("uri", "")
                if (uri.isNotEmpty()) list.add(Citation(m.optString("title").takeIf { it.isNotBlank() }, uri, "maps"))
            }
        }
        return list
    }

    private fun executeJson(
        url: String,
        method: String,
        apiKeyHeader: String? = null,
        bearerToken: String? = null,
        contentType: String = "application/json",
        body: String? = null,
    ): JSONObject {
        val text = executeText(url, method, apiKeyHeader, bearerToken, contentType, body)
        return if (text.isBlank()) JSONObject() else JSONObject(text)
    }

    private fun executeText(
        url: String,
        method: String,
        apiKeyHeader: String? = null,
        bearerToken: String? = null,
        contentType: String = "application/json",
        body: String? = null,
    ): String {
        val conn = openConnection(url, method, apiKeyHeader, bearerToken, contentType)
        return try {
            if (body != null) {
                conn.doOutput = true
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val code = conn.responseCode
            if (code in 200..299) {
                conn.inputStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            } else {
                throw mapHttpError(code, readErrorBody(conn), conn.getHeaderField("Retry-After"))
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: CoreError) {
            throw e
        } catch (_: SocketTimeoutException) {
            throw CoreError.Timeout()
        } catch (e: Exception) {
            throw CoreError.Network(e.message ?: "network error")
        } finally {
            conn.disconnect()
        }
    }

    private fun openConnection(
        url: String,
        method: String,
        apiKeyHeader: String? = null,
        bearerToken: String? = null,
        contentType: String = "application/json",
    ): HttpURLConnection {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 30_000
            readTimeout = 120_000
            setRequestProperty("Accept", "application/json")
            if (method != "GET" && method != "DELETE") {
                setRequestProperty("Content-Type", contentType)
            }
            apiKeyHeader?.let { setRequestProperty("x-goog-api-key", it) }
            bearerToken?.let { setRequestProperty("Authorization", "Bearer $it") }
        }
        return conn
    }

    private fun readErrorBody(conn: HttpURLConnection): String =
        runCatching { conn.errorStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty() }
            .getOrDefault("")

    private fun mapHttpError(status: Int, body: String, retryAfter: String?): CoreError {
        val message = runCatching {
            JSONObject(body).optJSONObject("error")?.optString("message", "")?.takeIf { it.isNotBlank() }
        }.getOrNull() ?: body.take(300).ifBlank { "HTTP $status" }
        return when (status) {
            400 -> CoreError.BadRequest(message)
            401 -> CoreError.Unauthorized(message)
            403 -> CoreError.Forbidden(message)
            429 -> CoreError.RateLimited(retryAfter?.trim()?.toIntOrNull())
            in 500..599 -> CoreError.Internal(message)
            else -> CoreError.Network("HTTP $status: $message")
        }
    }

    private fun requireApiKey(auth: AuthContext): String =
        auth.apiKey?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw CoreError.Unauthorized("missing Gemini API key")

    private fun requireDriveToken(auth: AuthContext): String =
        auth.driveAccessToken?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw CoreError.Unauthorized("missing Google Drive access token")

    private fun normalizeModelPath(model: String): String {
        val id = model.trim().trimStart('/').removePrefix("models/")
        if (id.isEmpty()) throw CoreError.BadRequest("invalid or empty model id")
        return "models/$id"
    }

    private fun encodeQuery(value: String): String = URLEncoder.encode(value, "UTF-8")

    private fun wrapPcmAsWav(pcm: ByteArray, sampleRate: Int, channels: Int, bitsPerSample: Int): ByteArray {
        val byteRate = sampleRate * channels * bitsPerSample / 8
        val blockAlign = channels * bitsPerSample / 8
        val totalLen = 44 + pcm.size
        val buf = ByteBuffer.allocate(totalLen).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("RIFF".toByteArray(Charsets.US_ASCII))
        buf.putInt(36 + pcm.size)
        buf.put("WAVE".toByteArray(Charsets.US_ASCII))
        buf.put("fmt ".toByteArray(Charsets.US_ASCII))
        buf.putInt(16)
        buf.putShort(1)
        buf.putShort(channels.toShort())
        buf.putInt(sampleRate)
        buf.putInt(byteRate)
        buf.putShort(blockAlign.toShort())
        buf.putShort(bitsPerSample.toShort())
        buf.put("data".toByteArray(Charsets.US_ASCII))
        buf.putInt(pcm.size)
        buf.put(pcm)
        return buf.array()
    }

    private companion object {
        const val GEMINI_BASE_URL = "https://generativelanguage.googleapis.com"
        const val DRIVE_BASE_URL = "https://www.googleapis.com"
        const val PROMPT_MIME = "application/vnd.google-makersuite.prompt"
    }
}
