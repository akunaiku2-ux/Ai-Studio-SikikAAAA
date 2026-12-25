package app.aistudio.mobile.rustbridge

import app.aistudio.mobile.contract.AuthContext
import app.aistudio.mobile.contract.Citation
import app.aistudio.mobile.contract.Content
import app.aistudio.mobile.contract.CoreError
import app.aistudio.mobile.contract.DriveFileMeta
import app.aistudio.mobile.contract.GenerateRequest
import app.aistudio.mobile.contract.GenerateResult
import app.aistudio.mobile.contract.LiveConfig
import app.aistudio.mobile.contract.LiveEvent
import app.aistudio.mobile.contract.MdBlock
import app.aistudio.mobile.contract.MdInline
import app.aistudio.mobile.contract.MediaEvent
import app.aistudio.mobile.contract.MediaRequest
import app.aistudio.mobile.contract.MediaResolution
import app.aistudio.mobile.contract.ModelInfo
import app.aistudio.mobile.contract.Part
import app.aistudio.mobile.contract.RunSettings
import app.aistudio.mobile.contract.SafetySetting
import app.aistudio.mobile.contract.StreamEvent
import app.aistudio.mobile.contract.StudioChunk
import app.aistudio.mobile.contract.StudioPrompt
import app.aistudio.mobile.contract.ThinkingConfig
import app.aistudio.mobile.contract.ThinkingLevel
import app.aistudio.mobile.contract.TokenCount
import app.aistudio.mobile.contract.ToolsConfig
import app.aistudio.mobile.contract.UploadEvent
import app.aistudio.mobile.contract.UsageInfo
import kotlinx.coroutines.CancellationException
import uniffi.aistudio_core.CoreException
import uniffi.aistudio_core.FfiAuthContext
import uniffi.aistudio_core.FfiCitation
import uniffi.aistudio_core.FfiContent
import uniffi.aistudio_core.FfiDriveFileMeta
import uniffi.aistudio_core.FfiGenerateRequest
import uniffi.aistudio_core.FfiGenerateResult
import uniffi.aistudio_core.FfiLiveConfig
import uniffi.aistudio_core.FfiLiveEvent
import uniffi.aistudio_core.FfiMdBlock
import uniffi.aistudio_core.FfiMdInline
import uniffi.aistudio_core.FfiMediaEvent
import uniffi.aistudio_core.FfiMediaRequest
import uniffi.aistudio_core.FfiMediaResolution
import uniffi.aistudio_core.FfiModelInfo
import uniffi.aistudio_core.FfiPart
import uniffi.aistudio_core.FfiRunSettings
import uniffi.aistudio_core.FfiSafetySetting
import uniffi.aistudio_core.FfiStreamEvent
import uniffi.aistudio_core.FfiStudioChunk
import uniffi.aistudio_core.FfiStudioPrompt
import uniffi.aistudio_core.FfiThinkingConfig
import uniffi.aistudio_core.FfiThinkingLevel
import uniffi.aistudio_core.FfiTokenCount
import uniffi.aistudio_core.FfiToolsConfig
import uniffi.aistudio_core.FfiUploadEvent
import uniffi.aistudio_core.FfiUsageInfo
import uniffi.aistudio_core.FfiVoiceSpec

internal fun CoreException.toContract(): CoreError = when (this) {
    is CoreException.BadRequest -> CoreError.BadRequest(detail)
    is CoreException.Unauthorized -> CoreError.Unauthorized(detail)
    is CoreException.Forbidden -> CoreError.Forbidden(detail)
    is CoreException.RateLimited -> CoreError.RateLimited(retryAfterSeconds)
    is CoreException.Network -> CoreError.Network(detail)
    is CoreException.Timeout -> CoreError.Timeout()
    is CoreException.Cancelled -> CoreError.Cancelled(partialText)
    is CoreException.Parse -> CoreError.Parse(detail)
    is CoreException.Internal -> CoreError.Internal(detail)
}

internal inline fun <T> mapErrors(block: () -> T): T = try {
    block()
} catch (ce: CancellationException) {
    throw ce
} catch (e: CoreError) {
    throw e
} catch (e: CoreException) {
    throw e.toContract()
} catch (e: VirtualMachineError) {
    throw e
} catch (_: Throwable) {
    // Unexpected exception messages can contain request URLs, tokens, or prompt data.
    throw CoreError.Internal("Unexpected native bridge error")
}

internal fun AuthContext.toFfi(): FfiAuthContext = FfiAuthContext(
    apiKey = apiKey,
    driveAccessToken = driveAccessToken,
)

internal fun Part.toFfi(): FfiPart = when (this) {
    is Part.Text -> FfiPart.Text(text, isThought, thoughtSignature)
    is Part.InlineData -> FfiPart.InlineData(mimeType, base64)
    is Part.FileData -> FfiPart.FileData(mimeType, fileUri)
    is Part.FunctionCall -> FfiPart.FunctionCall(name, argsJson)
    is Part.FunctionResponse -> FfiPart.FunctionResponse(name, responseJson)
}

internal fun FfiPart.toContract(): Part = when (this) {
    is FfiPart.Text -> Part.Text(text, isThought, thoughtSignature)
    is FfiPart.InlineData -> Part.InlineData(mimeType, base64)
    is FfiPart.FileData -> Part.FileData(mimeType, fileUri)
    is FfiPart.FunctionCall -> Part.FunctionCall(name, argsJson)
    is FfiPart.FunctionResponse -> Part.FunctionResponse(name, responseJson)
}

internal fun Content.toFfi(): FfiContent = FfiContent(role = role, parts = parts.map { it.toFfi() })

internal fun FfiContent.toContract(): Content = Content(role = role, parts = parts.map { it.toContract() })

internal fun ThinkingLevel.toFfi(): FfiThinkingLevel = when (this) {
    ThinkingLevel.MINIMAL -> FfiThinkingLevel.MINIMAL
    ThinkingLevel.LOW -> FfiThinkingLevel.LOW
    ThinkingLevel.MEDIUM -> FfiThinkingLevel.MEDIUM
    ThinkingLevel.HIGH -> FfiThinkingLevel.HIGH
}

internal fun FfiThinkingLevel.toContract(): ThinkingLevel = when (this) {
    FfiThinkingLevel.MINIMAL -> ThinkingLevel.MINIMAL
    FfiThinkingLevel.LOW -> ThinkingLevel.LOW
    FfiThinkingLevel.MEDIUM -> ThinkingLevel.MEDIUM
    FfiThinkingLevel.HIGH -> ThinkingLevel.HIGH
}

internal fun ThinkingConfig.toFfi(): FfiThinkingConfig = FfiThinkingConfig(
    level = level?.toFfi(),
    budgetTokens = budgetTokens,
    includeThoughts = includeThoughts,
)

internal fun FfiThinkingConfig.toContract(): ThinkingConfig = ThinkingConfig(
    level = level?.toContract(),
    budgetTokens = budgetTokens,
    includeThoughts = includeThoughts,
)

internal fun MediaResolution.toFfi(): FfiMediaResolution = when (this) {
    MediaResolution.UNSPECIFIED -> FfiMediaResolution.UNSPECIFIED
    MediaResolution.LOW -> FfiMediaResolution.LOW
    MediaResolution.MEDIUM -> FfiMediaResolution.MEDIUM
    MediaResolution.HIGH -> FfiMediaResolution.HIGH
    MediaResolution.ULTRA_HIGH -> FfiMediaResolution.ULTRA_HIGH
}

internal fun FfiMediaResolution.toContract(): MediaResolution = when (this) {
    FfiMediaResolution.UNSPECIFIED -> MediaResolution.UNSPECIFIED
    FfiMediaResolution.LOW -> MediaResolution.LOW
    FfiMediaResolution.MEDIUM -> MediaResolution.MEDIUM
    FfiMediaResolution.HIGH -> MediaResolution.HIGH
    FfiMediaResolution.ULTRA_HIGH -> MediaResolution.ULTRA_HIGH
}

internal fun RunSettings.toFfi(): FfiRunSettings = FfiRunSettings(
    temperature = temperature,
    topP = topP,
    topK = topK,
    maxOutputTokens = maxOutputTokens,
    stopSequences = stopSequences,
    thinking = thinking?.toFfi(),
    mediaResolution = mediaResolution.toFfi(),
    responseMimeType = responseMimeType,
    responseSchemaJson = responseSchemaJson,
    safety = safety.map { FfiSafetySetting(it.category, it.threshold) },
)

internal fun FfiRunSettings.toContract(): RunSettings = RunSettings(
    temperature = temperature,
    topP = topP,
    topK = topK,
    maxOutputTokens = maxOutputTokens,
    stopSequences = stopSequences,
    thinking = thinking?.toContract(),
    mediaResolution = mediaResolution.toContract(),
    responseMimeType = responseMimeType,
    responseSchemaJson = responseSchemaJson,
    safety = safety.map { SafetySetting(it.category, it.threshold) },
)

internal fun ToolsConfig.toFfi(): FfiToolsConfig = FfiToolsConfig(
    googleSearch = googleSearch,
    googleMaps = googleMaps,
    urlContext = urlContext,
    codeExecution = codeExecution,
    functionDeclarationsJson = functionDeclarationsJson,
)

internal fun GenerateRequest.toFfi(): FfiGenerateRequest = FfiGenerateRequest(
    model = model,
    systemInstruction = systemInstruction,
    contents = contents.map { it.toFfi() },
    settings = settings.toFfi(),
    tools = tools.toFfi(),
    useInteractionsApi = useInteractionsApi,
    previousInteractionId = previousInteractionId,
)

internal fun FfiCitation.toContract(): Citation = Citation(title = title, uri = uri, kind = kind)

internal fun FfiUsageInfo.toContract(): UsageInfo = UsageInfo(
    promptTokens = promptTokens,
    outputTokens = outputTokens,
    thoughtTokens = thoughtTokens,
    totalTokens = totalTokens,
)

internal fun FfiStreamEvent.toContract(): StreamEvent = when (this) {
    is FfiStreamEvent.TextDelta -> StreamEvent.TextDelta(text)
    is FfiStreamEvent.ThoughtDelta -> StreamEvent.ThoughtDelta(text)
    is FfiStreamEvent.Grounding -> StreamEvent.Grounding(citations.map { it.toContract() })
    is FfiStreamEvent.Call -> StreamEvent.Call(name, argsJson)
    is FfiStreamEvent.Usage -> StreamEvent.Usage(usage.toContract())
    is FfiStreamEvent.InteractionId -> StreamEvent.InteractionId(id)
    is FfiStreamEvent.Finished -> StreamEvent.Finished(reason)
}

internal fun FfiGenerateResult.toContract(): GenerateResult = GenerateResult(
    contents = contents.map { it.toContract() },
    usage = usage?.toContract(),
    citations = citations.map { it.toContract() },
    interactionId = interactionId,
)

internal fun FfiTokenCount.toContract(): TokenCount = TokenCount(totalTokens = totalTokens)

internal fun FfiModelInfo.toContract(): ModelInfo = ModelInfo(
    id = id,
    displayName = displayName,
    description = description,
    inputTokenLimit = inputTokenLimit,
    outputTokenLimit = outputTokenLimit,
    supportsThinking = supportsThinking,
    supportsMultimodal = supportsMultimodal,
    isMedia = isMedia,
    isFast = isFast,
    supportsThinkingLevels = supportsThinkingLevels,
    supportsThinkingBudget = supportsThinkingBudget,
    supportsTools = supportsTools,
    supportsMediaResolution = supportsMediaResolution,
    supportsSafetySettings = supportsSafetySettings,
    supportsLive = supportsLive,
)

internal fun FfiUploadEvent.toContract(): UploadEvent = when (this) {
    is FfiUploadEvent.Progress -> UploadEvent.Progress(sentBytes, totalBytes)
    is FfiUploadEvent.Done -> UploadEvent.Done(fileUri, mimeType, name)
}

internal fun LiveConfig.toFfi(): FfiLiveConfig = FfiLiveConfig(
    model = model,
    voiceName = voiceName,
    responseAudio = responseAudio,
    systemInstruction = systemInstruction,
    affectiveDialog = affectiveDialog,
    proactiveAudio = proactiveAudio,
    withVideo = withVideo,
    manualActivityDetection = manualActivityDetection,
)

internal fun FfiLiveEvent.toContract(): LiveEvent = when (this) {
    is FfiLiveEvent.AudioChunk -> LiveEvent.AudioChunk(pcm24k)
    is FfiLiveEvent.Transcript -> LiveEvent.Transcript(text, fromUser)
    is FfiLiveEvent.Interrupted -> LiveEvent.Interrupted
    is FfiLiveEvent.TurnComplete -> LiveEvent.TurnComplete
    is FfiLiveEvent.Failed -> LiveEvent.Failed(error.toContract())
}

internal fun MediaRequest.toFfi(): FfiMediaRequest = when (this) {
    is MediaRequest.Image -> FfiMediaRequest.Image(model, prompt, aspectRatio, count)
    is MediaRequest.Video -> FfiMediaRequest.Video(model, prompt, aspectRatio, imageBase64)
    is MediaRequest.Speech -> FfiMediaRequest.Speech(
        model = model,
        text = text,
        voices = voices.map { (speaker, voice) -> FfiVoiceSpec(speaker, voice) },
    )
    is MediaRequest.Music -> FfiMediaRequest.Music(model, prompt)
}

internal fun FfiMediaEvent.toContract(): MediaEvent = when (this) {
    is FfiMediaEvent.Progress -> MediaEvent.Progress(fraction)
    is FfiMediaEvent.Result -> MediaEvent.Result(mimeType, bytes)
}

internal fun FfiDriveFileMeta.toContract(): DriveFileMeta = DriveFileMeta(
    id = id,
    name = name,
    modifiedTimeIso = modifiedTimeIso,
    mimeType = mimeType,
)

internal fun StudioChunk.toFfi(): FfiStudioChunk = FfiStudioChunk(
    role = role,
    text = text,
    isThought = isThought,
    parts = parts.map { it.toFfi() },
)

internal fun FfiStudioChunk.toContract(): StudioChunk = StudioChunk(
    role = role,
    text = text,
    isThought = isThought,
    parts = parts.map { it.toContract() },
)

internal fun StudioPrompt.toFfi(): FfiStudioPrompt = FfiStudioPrompt(
    title = title,
    systemInstruction = systemInstruction,
    settings = settings.toFfi(),
    model = model,
    chunks = chunks.map { it.toFfi() },
    extraJson = extraJson,
)

internal fun FfiStudioPrompt.toContract(): StudioPrompt = StudioPrompt(
    title = title,
    systemInstruction = systemInstruction,
    settings = settings.toContract(),
    model = model,
    chunks = chunks.map { it.toContract() },
    extraJson = extraJson,
)

internal fun FfiMdInline.toContract(): MdInline = when (this) {
    is FfiMdInline.Text -> MdInline.Text(text)
    is FfiMdInline.Bold -> MdInline.Bold(children.map { it.toContract() })
    is FfiMdInline.Italic -> MdInline.Italic(children.map { it.toContract() })
    is FfiMdInline.Code -> MdInline.Code(text)
    is FfiMdInline.Link -> MdInline.Link(url, children.map { it.toContract() })
}

internal fun FfiMdBlock.toContract(): MdBlock = when (this) {
    is FfiMdBlock.Heading -> MdBlock.Heading(level, inlines.map { it.toContract() })
    is FfiMdBlock.Paragraph -> MdBlock.Paragraph(inlines.map { it.toContract() })
    is FfiMdBlock.CodeBlock -> MdBlock.CodeBlock(language, code, closed)
    is FfiMdBlock.Quote -> MdBlock.Quote(children.map { it.toContract() })
    is FfiMdBlock.ListBlock -> MdBlock.ListBlock(
        ordered = ordered,
        items = items.map { item -> item.blocks.map { it.toContract() } },
    )
    is FfiMdBlock.Table -> MdBlock.Table(
        header = header.map { cell -> cell.inlines.map { it.toContract() } },
        rows = rows.map { row -> row.cells.map { cell -> cell.inlines.map { it.toContract() } } },
    )
    is FfiMdBlock.MathBlock -> MdBlock.MathBlock(latex)
    is FfiMdBlock.Rule -> MdBlock.Rule
}
