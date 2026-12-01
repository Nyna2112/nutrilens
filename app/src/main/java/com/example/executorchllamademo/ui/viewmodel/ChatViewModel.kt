/*
 * Copyright (c) Meta Platforms, Inc. and affiliates.
 * All rights reserved.
 *
 * This source code is licensed under the BSD-style license found in the
 * LICENSE file in the root directory of this source tree.
 */

package com.example.executorchllamademo.ui.viewmodel
import com.example.executorchllamademo.FoodClassifier
import com.example.executorchllamademo.ObjectClassifier
import com.example.executorchllamademo.NutritionProvider
import com.example.executorchllamademo.NutritionInfo
import com.example.executorchllamademo.NutritionRepository
import com.example.executorchllamademo.NutritionEntry
import com.example.executorchllamademo.PredictionDetail
import com.example.executorchllamademo.FoodPromptBuilder
import com.example.executorchllamademo.FoodMatcher
import com.example.executorchllamademo.SafetyFilter
import com.example.executorchllamademo.InputChecks
import com.example.executorchllamademo.MealCalculator
import com.example.executorchllamademo.MealAdvisor
import com.example.executorchllamademo.MealCardData
import com.example.executorchllamademo.PortionAnalyser
import com.example.executorchllamademo.ProfileStore
import com.example.executorchllamademo.ShareCard
import com.example.executorchllamademo.AssessServer.Companion.MULTI_FOOD_AMOUNT_NOTE
import com.example.executorchllamademo.AssessServer.Companion.MULTI_FOOD_PHOTO_NOTE
import com.example.executorchllamademo.AssessServer.Companion.SECOND_FOOD_HINT
import android.provider.OpenableColumns
import com.example.executorchllamademo.AssessModelAccessor
import java.util.Locale
import android.graphics.BitmapFactory
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import com.example.executorchllamademo.BackendType
import com.example.executorchllamademo.AppSettings
import com.example.executorchllamademo.DemoSharedPreferences
import com.example.executorchllamademo.ETImage
import com.example.executorchllamademo.ETLogging
import com.example.executorchllamademo.Message
import com.example.executorchllamademo.MessageType
import com.example.executorchllamademo.ModelConfiguration
import com.example.executorchllamademo.ModelType
import com.example.executorchllamademo.ModelUtils
import com.example.executorchllamademo.PromptFormat
import com.example.executorchllamademo.ModuleSettings
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.InstanceCreator
import com.google.gson.reflect.TypeToken
import org.json.JSONException
import org.json.JSONObject
import org.pytorch.executorch.ExecutorchRuntimeException
import org.pytorch.executorch.extension.llm.LlmCallback
import org.pytorch.executorch.extension.llm.LlmModule
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Paths
import java.util.concurrent.Executor


class ChatViewModel(application: Application) : AndroidViewModel(application), LlmCallback, AssessModelAccessor {

    private val _messages = mutableStateListOf<Message>()
    val messages: List<Message> = _messages

data class FoodAnalysisResult(
    val imageUri: Uri,
    val details: List<PredictionDetail>,
    val outcome: InputChecks.PhotoOutcome = InputChecks.PhotoOutcome.OK
) {
    val predictions: List<FoodClassifier.Prediction>
        get() = details.map { FoodClassifier.Prediction(it.label, it.confidence) }
}

var isAnalyzingFood by mutableStateOf(false)
    private set

var foodAnalysisResult by mutableStateOf<FoodAnalysisResult?>(null)
    private set

var foodAnalysisError by mutableStateOf<String?>(null)
    private set

private var foodAnalysisRequestId = 0
/** Top guesses waiting for the user to pick one (empty list = waiting for a typed description). */
private var pendingFoodChoices: List<PredictionDetail>? = null
/** Caption sent with the photo whose guesses are pending (may hold a portion like "300 g"). */
private var pendingCaption: String? = null

    var inputText by mutableStateOf("")
    override var isModelReady by mutableStateOf(false)
    override var isGenerating by mutableStateOf(false)
    var thinkMode by mutableStateOf(false)
    var showMediaSelector by mutableStateOf(false)
    var ramUsage by mutableStateOf("0 MB")
    var showMediaButtons by mutableStateOf(false)
    var supportsImageInput by mutableStateOf(false)
    var supportsAudioInput by mutableStateOf(false)

    // Thinking mode state: tracks whether we're inside a <think>...</think> block
    private var isInThinkingBlock = false

    private val _selectedImages = mutableStateListOf<Uri>()
    val selectedImages: List<Uri> = _selectedImages

    // Dialog states
    var showModelLoadErrorDialog by mutableStateOf(false)
    var modelLoadError by mutableStateOf("")

    // LoRA mode state
    var isLoraMode by mutableStateOf(false)
        private set
    var availableModels by mutableStateOf<List<ModelConfiguration>>(emptyList())
        private set
    var activeModelId by mutableStateOf("")
        private set

    // Map of loaded LlmModules by model ID for LoRA mode
    private val loadedModules = mutableMapOf<String, LlmModule>()

    private var module: LlmModule? = null
    private var resultMessage: Message? = null
    private val demoSharedPreferences = DemoSharedPreferences(application)
    private var currentSettingsFields = ModuleSettings()
    private var appSettings = AppSettings()
    private var promptID = 0
    private var sawStartHeaderId = false
    private var audioFileToPrefill: String? = null
    private var shouldAddSystemPrompt = true

    private val executor: Executor = Executors.newSingleThreadExecutor()
    private val contentResolver = application.contentResolver

    init {
        // Check for clear chat history flag BEFORE loading saved messages
        val moduleSettings = demoSharedPreferences.getModuleSettings()
        appSettings = demoSharedPreferences.getAppSettings()
        if (moduleSettings.isClearChatHistory) {
            // Clear the flag and don't load messages
            // Keep isLoadModel flag so model still loads in checkAndLoadSettings()
            demoSharedPreferences.removeExistingMessages()
            demoSharedPreferences.saveModuleSettings(moduleSettings.copy(isClearChatHistory = false))
            // Don't update currentSettingsFields here - let checkAndLoadSettings() handle it
            // so it detects the change and loads the model if needed
        } else {
            loadSavedMessages()
        }
    }

    private fun loadSavedMessages() {
        val appSettings = demoSharedPreferences.getAppSettings()
        // Only load saved messages if saveChatHistory is enabled
        if (!appSettings.saveChatHistory) {
            // Clear any existing saved messages since saving is disabled
            demoSharedPreferences.removeExistingMessages()
            return
        }

        val existingMsgJSON = demoSharedPreferences.getSavedMessages()
        if (existingMsgJSON.isNotEmpty()) {
            // Use InstanceCreator so that Gson calls the Message constructor (which
            // assigns default values like id = UUID). Without this, Gson uses
            // Unsafe.allocateInstance() and fields missing from old JSON become null.
            val gson = GsonBuilder()
                .registerTypeAdapter(Message::class.java, InstanceCreator<Message> {
                    Message("", false, MessageType.TEXT, 0)
                })
                .create()
            val type = object : TypeToken<ArrayList<Message>>() {}.type
            val savedMessages: ArrayList<Message>? = gson.fromJson(existingMsgJSON, type)
            savedMessages?.let { saved ->
                // A reply saved half-way (app closed while Llama was writing) must not show a loader forever.
                saved.forEach { it.pending = false }
                val it = saved.filterNot { m ->
                    !m.isSent && m.messageType == MessageType.TEXT && m.text.isEmpty() && m.thinkingContent.isEmpty()
                }
                _messages.addAll(it)
                promptID = _messages.maxOfOrNull { msg -> msg.promptID }?.plus(1) ?: 0
            }
        }
    }

    fun saveMessages() {
        val appSettings = demoSharedPreferences.getAppSettings()
        // Only save messages if saveChatHistory is enabled
        if (appSettings.saveChatHistory) {
            demoSharedPreferences.addMessages(_messages.toList())
        } else {
            // Make sure no messages are persisted
            demoSharedPreferences.removeExistingMessages()
        }
    }

    private val systemPromptMessage = "To get started, select your desired model and tokenizer from the top right corner"

    fun checkAndLoadSettings() {
        val updatedSettingsFields = demoSharedPreferences.getModuleSettings()
        appSettings = demoSharedPreferences.getAppSettings()
        val isUpdated = currentSettingsFields != updatedSettingsFields
        val isLoadModel = updatedSettingsFields.isLoadModel

        // Update LoRA mode state
        isLoraMode = updatedSettingsFields.isLoraMode
        availableModels = updatedSettingsFields.models
        activeModelId = updatedSettingsFields.activeModelId

        if (isUpdated) {
            val settingsAfterClear = checkForClearChatHistory(updatedSettingsFields)

            if (isLoadModel) {
                // Update local copy BEFORE checking media capabilities
                val settingsWithLoadFlagCleared = settingsAfterClear.copy(isLoadModel = false)
                currentSettingsFields = settingsWithLoadFlagCleared
                demoSharedPreferences.saveModuleSettings(settingsWithLoadFlagCleared)

                // Update media capabilities after settings are updated
                setBackendMode(settingsAfterClear.backendType)

                if (isLoraMode && settingsAfterClear.hasModels()) {
                    // LoRA mode: Load all configured models
                    loadLoraModels(settingsAfterClear)
                } else {
                    // Legacy single-model mode
                    loadLocalModelAndParameters(
                        settingsAfterClear.modelFilePath,
                        settingsAfterClear.tokenizerFilePath,
                        settingsAfterClear.dataPath,
                        settingsAfterClear.temperature.toFloat()
                    )
                }
            } else {
                currentSettingsFields = settingsAfterClear.copy()
                // Update media capabilities after settings are updated
                setBackendMode(settingsAfterClear.backendType)
                if (module == null && loadedModules.isEmpty()) {
                    addSystemMessage(systemPromptMessage)
                }
            }
        } else {
            // Settings unchanged, but still update media capabilities for current settings
            setBackendMode(updatedSettingsFields.backendType)
            val modelPath = updatedSettingsFields.modelFilePath
            val tokenizerPath = updatedSettingsFields.tokenizerFilePath
            if (modelPath.isEmpty() || tokenizerPath.isEmpty()) {
                if (!isLoraMode || !updatedSettingsFields.hasModels()) {
                    addSystemMessage(systemPromptMessage)
                }
            }
        }
    }

    /**
     * Loads all models configured in LoRA mode.
     */
    private fun loadLoraModels(settings: ModuleSettings) {
        Thread {
            val sharedDataPath = settings.getEffectiveDataPath()
            
            // Build detailed loading message with args for each model
            val loadingDetails = StringBuilder("Loading ${settings.models.size} LoRA model(s):\n")
            settings.models.forEachIndexed { index, modelConfig ->
                if (modelConfig.isValid()) {
                    val dataFiles = mutableListOf<String>()
                    if (sharedDataPath.isNotEmpty()) {
                        dataFiles.add(sharedDataPath)
                    }
                    dataFiles.addAll(modelConfig.adapterFilePaths)
                    
                    loadingDetails.append("\n${index + 1}. ${modelConfig.displayName}\n")
                    loadingDetails.append("   PTE: ${modelConfig.modelFilePath.substringAfterLast('/')}\n")
                    loadingDetails.append("   Tokenizer: ${modelConfig.tokenizerFilePath.substringAfterLast('/')}\n")
                    loadingDetails.append("   Data files: ${if (dataFiles.isEmpty()) "none" else dataFiles.joinToString(", ") { it.substringAfterLast('/') }}\n")
                }
            }
            
            val modelLoadingMessage = Message(loadingDetails.toString(), false, MessageType.SYSTEM, 0)
            _messages.add(modelLoadingMessage)
            isModelReady = false

            var loadedCount = 0
            var firstLoadedModelId: String? = null

            for (modelConfig in settings.models) {
                if (!modelConfig.isValid()) continue

                try {
                    // Build dataFiles list: foundation PTD + adapter PTDs
                    val dataFiles = mutableListOf<String>()
                    if (sharedDataPath.isNotEmpty()) {
                        dataFiles.add(sharedDataPath)
                    }
                    dataFiles.addAll(modelConfig.adapterFilePaths)

                    val dataFilesLog = if (dataFiles.isEmpty()) "no data files" else dataFiles.joinToString(", ")
                    ETLogging.getInstance().log(
                        "LoRA: Loading model ${modelConfig.displayName} with tokenizer ${modelConfig.tokenizerFilePath}, data files: $dataFilesLog"
                    )

                    val runStartTime = System.currentTimeMillis()
                    val llmModule = LlmModule(
                        ModelUtils.getModelCategory(modelConfig.modelType, modelConfig.backendType),
                        modelConfig.modelFilePath,
                        modelConfig.tokenizerFilePath,
                        modelConfig.temperature.toFloat(),
                        dataFiles
                    )

                    llmModule.load()
                    val loadDuration = System.currentTimeMillis() - runStartTime

                    // Store in map
                    loadedModules[modelConfig.id] = llmModule
                    loadedCount++

                    if (firstLoadedModelId == null) {
                        firstLoadedModelId = modelConfig.id
                    }

                    ETLogging.getInstance().log(
                        "LoRA: Loaded ${modelConfig.displayName} in ${loadDuration.toFloat() / 1000} sec"
                    )
                } catch (e: ExecutorchRuntimeException) {
                    ETLogging.getInstance().log("LoRA: Failed to load ${modelConfig.displayName}: ${e.message}")
                    _messages.add(Message("Failed to load ${modelConfig.displayName}: ${e.message}", false, MessageType.SYSTEM, 0))
                }
            }

            _messages.remove(modelLoadingMessage)

            if (loadedCount > 0) {
                // Set the active module
                val activeId = if (settings.activeModelId.isNotEmpty() && loadedModules.containsKey(settings.activeModelId)) {
                    settings.activeModelId
                } else {
                    firstLoadedModelId ?: ""
                }

                activeModelId = activeId
                module = loadedModules[activeId]

                val activeModelName = settings.getModelById(activeId)?.displayName ?: "Unknown"
                _messages.add(Message(
                    "Successfully loaded $loadedCount model(s). Active: $activeModelName. Use the switch button to change models.",
                    false, MessageType.SYSTEM, 0
                ))
                isModelReady = true
            } else {
                _messages.add(Message("No models loaded. Please check your configuration.", false, MessageType.SYSTEM, 0))
                isModelReady = false
            }
        }.start()
    }

    /**
     * Switches to a different model in LoRA mode.
     * Creates a new LlmModule with the selected PTE and the same PTD.
     */
    fun switchToModel(modelId: String) {
        if (!isLoraMode) return
        if (isGenerating) {
            addSystemMessage("Cannot switch models while generating. Please wait or stop generation.")
            return
        }

        val modelConfig = currentSettingsFields.getModelById(modelId)
        if (modelConfig == null) {
            addSystemMessage("Model not found.")
            return
        }

        // Check if model is already loaded
        if (loadedModules.containsKey(modelId)) {
            // Just switch to the already loaded module
            module = loadedModules[modelId]
            activeModelId = modelId

            // Update settings with new active model
            currentSettingsFields = currentSettingsFields.setActiveModel(modelId)
            demoSharedPreferences.saveModuleSettings(currentSettingsFields)

            addSystemMessage("Switched to ${modelConfig.displayName}")
            ETLogging.getInstance().log("LoRA: Switched to already loaded model ${modelConfig.displayName}")
        } else {
            // Need to load the model first
            Thread {
                val sharedDataPath = currentSettingsFields.getEffectiveDataPath()
                addSystemMessage("Loading ${modelConfig.displayName}...")
                isModelReady = false

                try {
                    // Build dataFiles list: foundation PTD + adapter PTDs
                    val dataFiles = mutableListOf<String>()
                    if (sharedDataPath.isNotEmpty()) {
                        dataFiles.add(sharedDataPath)
                    }
                    dataFiles.addAll(modelConfig.adapterFilePaths)

                    val runStartTime = System.currentTimeMillis()
                    val llmModule = LlmModule(
                        ModelUtils.getModelCategory(modelConfig.modelType, modelConfig.backendType),
                        modelConfig.modelFilePath,
                        modelConfig.tokenizerFilePath,
                        modelConfig.temperature.toFloat(),
                        dataFiles
                    )

                    llmModule.load()
                    val loadDuration = System.currentTimeMillis() - runStartTime

                    // Store and switch
                    loadedModules[modelId] = llmModule
                    module = llmModule
                    activeModelId = modelId

                    // Update settings
                    currentSettingsFields = currentSettingsFields.setActiveModel(modelId)
                    demoSharedPreferences.saveModuleSettings(currentSettingsFields)

                    addSystemMessage("Switched to ${modelConfig.displayName} (loaded in ${loadDuration.toFloat() / 1000} sec)")
                    ETLogging.getInstance().log("LoRA: Loaded and switched to ${modelConfig.displayName} in ${loadDuration.toFloat() / 1000} sec")
                    isModelReady = true
                } catch (e: ExecutorchRuntimeException) {
                    addSystemMessage("Failed to load ${modelConfig.displayName}: ${e.message}")
                    ETLogging.getInstance().log("LoRA: Failed to load ${modelConfig.displayName}: ${e.message}")
                    isModelReady = loadedModules.isNotEmpty()
                }
            }.start()
        }
    }

    private fun setBackendMode(backendType: BackendType) {
        // Media buttons visibility depends on backend (MediaTek doesn't support media)
        val backendSupportsMedia = when (backendType) {
            BackendType.XNNPACK, BackendType.QUALCOMM, BackendType.VULKAN -> true
            BackendType.MEDIATEK -> false
        }
        updateMediaCapabilities(backendSupportsMedia)
    }

    private fun updateMediaCapabilities(backendSupportsMedia: Boolean) {
        // In LoRA mode, use foundation model type; otherwise use regular model type
        val modelType = if (currentSettingsFields.isLoraMode) {
            currentSettingsFields.foundationModelType
        } else {
            currentSettingsFields.modelType
        }
        
        supportsImageInput = backendSupportsMedia && modelType.supportsImage()
        supportsAudioInput = backendSupportsMedia && modelType.supportsAudio()
        showMediaButtons = supportsImageInput || supportsAudioInput
        ETLogging.getInstance().log("updateMediaCapabilities: modelType=$modelType, supportsImage=${modelType.supportsImage()}, supportsAudio=${modelType.supportsAudio()}, showMediaButtons=$showMediaButtons")
    }

    private fun getCapabilityDescription(modelType: ModelType): String {
        return when {
            modelType.supportsImage() && modelType.supportsAudio() ->
                "You can send text, images, or audio for inference."
            modelType.supportsImage() ->
                "You can send text or images for inference."
            modelType.supportsAudio() ->
                "You can send text or audio for inference."
            else ->
                "You can send text for inference."
        }
    }

    private fun checkForClearChatHistory(updatedSettingsFields: ModuleSettings): ModuleSettings {
        if (updatedSettingsFields.isClearChatHistory) {
            _messages.clear()
            demoSharedPreferences.removeExistingMessages()
            val clearedSettings = updatedSettingsFields.copy(isClearChatHistory = false)
            demoSharedPreferences.saveModuleSettings(clearedSettings)
            module?.resetContext()
            shouldAddSystemPrompt = true
            promptID = 0
            return clearedSettings
        }
        return updatedSettingsFields
    }

    private fun loadLocalModelAndParameters(
        modelFilePath: String,
        tokenizerFilePath: String,
        dataPath: String,
        temperature: Float
    ) {
        Thread {
            setLocalModel(modelFilePath, tokenizerFilePath, dataPath, temperature)
        }.start()
    }

    private fun setLocalModel(
        modelPath: String,
        tokenizerPath: String,
        dataPath: String,
        temperature: Float
    ) {
        val modelLoadingMessage = Message("Loading model...", false, MessageType.SYSTEM, 0)
        ETLogging.getInstance().log(
            "Loading model $modelPath with tokenizer $tokenizerPath data path $dataPath"
        )

        isModelReady = false
        _messages.add(modelLoadingMessage)

        val runStartTime = System.currentTimeMillis()
        module = if (dataPath.isEmpty()) {
            LlmModule(
                ModelUtils.getModelCategory(
                    currentSettingsFields.modelType,
                    currentSettingsFields.backendType
                ),
                modelPath,
                tokenizerPath,
                temperature
            )
        } else {
            LlmModule(
                ModelUtils.getModelCategory(
                    currentSettingsFields.modelType,
                    currentSettingsFields.backendType
                ),
                modelPath,
                tokenizerPath,
                temperature,
                dataPath
            )
        }

        var loadDuration = System.currentTimeMillis() - runStartTime
        var modelInfo: String

        var loadSuccess = false
        try {
            module?.load()
            val pteName = modelPath.substringAfterLast('/')
            val tokenizerName = tokenizerPath.substringAfterLast('/')
            val capabilityText = getCapabilityDescription(currentSettingsFields.modelType)
            modelInfo = "Successfully loaded model. $pteName and tokenizer $tokenizerName in ${loadDuration.toFloat() / 1000} sec. $capabilityText"

            if (currentSettingsFields.modelType == ModelType.LLAVA_1_5) {
                val llavaPresetPrompt = PromptFormat.getLlavaPresetPrompt()
                ETLogging.getInstance().log("Llava start prefill prompt: $llavaPresetPrompt")
                module?.prefillPrompt(llavaPresetPrompt)
                ETLogging.getInstance().log("Llava completes prefill prompt")
            }
            loadSuccess = true
        } catch (e: ExecutorchRuntimeException) {
            modelInfo = "Model load failure: ${e.message}"
            loadDuration = 0
            modelLoadError = modelInfo
            showModelLoadErrorDialog = true
        }

        val modelLoadedMessage = Message(modelInfo, false, MessageType.SYSTEM, 0)
        val modelLoggingInfo = "Model path: $modelPath\n" +
                "Tokenizer path: $tokenizerPath\n" +
                "Backend: ${currentSettingsFields.backendType}\n" +
                "ModelType: ${ModelUtils.getModelCategory(currentSettingsFields.modelType, currentSettingsFields.backendType)}\n" +
                "Temperature: $temperature\n" +
                "Model loaded time: $loadDuration ms"
        ETLogging.getInstance().log("Load complete. $modelLoggingInfo")

        isModelReady = loadSuccess
        _messages.remove(modelLoadingMessage)
        _messages.add(modelLoadedMessage)
        maybeAutoSend()
    }

    fun updateMemoryUsage() {
        val context = getApplication<Application>()
        val memoryInfo = ActivityManager.MemoryInfo()
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            ?: return
        activityManager.getMemoryInfo(memoryInfo)
        val totalMem = memoryInfo.totalMem / (1024 * 1024)
        val availableMem = memoryInfo.availMem / (1024 * 1024)
        val usedMem = totalMem - availableMem
        ramUsage = "${usedMem}MB"
    }

    fun toggleThinkMode() {
        thinkMode = !thinkMode
        val thinkingModeText = if (thinkMode) "on" else "off"
        _messages.add(Message("Thinking mode is $thinkingModeText", false, MessageType.SYSTEM, 0))
    }

    fun toggleMediaSelector() {
        showMediaSelector = !showMediaSelector
    }

    fun analyzeFoodImage(uri: Uri) {
        val requestId = ++foodAnalysisRequestId
        isAnalyzingFood = true
        foodAnalysisError = null

        viewModelScope.launch(Dispatchers.Default) {
            fun fail(reply: String) {
                if (requestId == foodAnalysisRequestId) {
                    foodAnalysisError = reply
                    isAnalyzingFood = false
                    maybeAutoSend()
                }
            }
            try {
                val resolver = getApplication<Application>().contentResolver
                val size = resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
                    if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null
                }
                if (size != null) InputChecks.checkFileSize(size)?.let { return@launch fail(it) }

                // Decode at most ~1024 px so large camera photos don't run out of memory.
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@launch fail(InputChecks.NOT_IMAGE_REPLY)
                var sample = 1
                while (bounds.outWidth / (sample * 2) >= 1024 && bounds.outHeight / (sample * 2) >= 1024) sample *= 2
                val bitmap = resolver.openInputStream(uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream, null, BitmapFactory.Options().apply { inSampleSize = sample })
                } ?: return@launch fail(InputChecks.NOT_IMAGE_REPLY)

                val quality = InputChecks.measure(bitmap)
                val classification = FoodClassifier(getApplication()).use { it.classifyDetailed(bitmap, topK = 3) }
                // Food / non-food check, only needed when the food model isn't confident.
                val topConfidence = classification.predictions.firstOrNull()?.confidence ?: 0f
                val foodScene = if (topConfidence < FoodPromptBuilder.CONFIDENT_THRESHOLD) {
                    ObjectClassifier(getApplication()).use { it.foodScore(bitmap) }
                } else null
                bitmap.recycle()

                val details = classification.predictions.map { prediction ->
                    PredictionDetail(
                        label = prediction.label,
                        confidence = prediction.confidence,
                        nutrition = nutritionRepo.getNutrition(prediction.label)
                    )
                }
                val outcome = InputChecks.photoOutcome(quality, details.firstOrNull()?.confidence, classification.backgroundScore, foodScene)

                if (requestId == foodAnalysisRequestId) {
                    foodAnalysisResult = FoodAnalysisResult(uri, details, outcome)
                    isAnalyzingFood = false
                    maybeAutoSend()
                    Log.d(
                        "ChatViewModel",
                        "Food photo: outcome=$outcome brightness=${quality.brightness.toInt()} sharpness=${quality.sharpness.toInt()} " +
                            "background=${classification.backgroundScore} guesses=${details.map { "${it.label} (${(it.confidence * 100).toInt()}%)" }}"
                    )
                }
            } catch (e: Exception) {
                Log.e("ChatViewModel", "Error analyzing food image: ${e.message}", e)
                fail("I couldn't read this photo. Please try another one, or type what the meal is.")
            }
        }
    }

    fun addImage(uri: Uri) {
        if (_selectedImages.size < MAX_NUM_OF_IMAGES) {
            _selectedImages.add(uri)
            analyzeFoodImage(uri)
            prefillImageIfNeeded()
        }
    }

    fun removeImage(uri: Uri) {
        _selectedImages.remove(uri)
        if (_selectedImages.isEmpty()) {
            foodAnalysisResult = null
            isAnalyzingFood = false
            foodAnalysisError = null
        }
    }

    fun clearImages() {
        _selectedImages.clear()
        foodAnalysisResult = null
        isAnalyzingFood = false
        foodAnalysisError = null
    }

    fun setAudioFile(path: String) {
        audioFileToPrefill = path
        _messages.add(Message("Selected audio: $path", false, MessageType.SYSTEM, 0))
    }

    private fun prefillImageIfNeeded() {
        if (currentSettingsFields.modelType == ModelType.LLAVA_1_5 ||
            currentSettingsFields.modelType == ModelType.GEMMA_3
        ) {
            val processedImageList = getProcessedImagesForModel(_selectedImages)
            if (processedImageList.isNotEmpty()) {
                _messages.add(
                    Message("Starting image prefill.", false, MessageType.SYSTEM, 0)
                )
                executor.execute {
                    android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_MORE_FAVORABLE)
                    ETLogging.getInstance().log("Starting runnable prefill image")
                    val img = processedImageList[0]
                    ETLogging.getInstance().log("Starting prefill image")
                    if (currentSettingsFields.modelType == ModelType.LLAVA_1_5) {
                        module?.prefillImages(
                            img.getInts(),
                            img.width,
                            img.height,
                            ModelUtils.VISION_MODEL_IMAGE_CHANNELS
                        )
                    } else if (currentSettingsFields.modelType == ModelType.GEMMA_3) {
                        val gemmaPreImagePrompt = PromptFormat.getGemmaPreImagePrompt()
                        ETLogging.getInstance().log("Gemma prefill pre-image prompt: $gemmaPreImagePrompt")
                        module?.prefillPrompt(gemmaPreImagePrompt)
                        module?.prefillImages(
                            img.getFloats(),
                            img.width,
                            img.height,
                            ModelUtils.VISION_MODEL_IMAGE_CHANNELS
                        )
                    }
                }
            }
        }
    }

    private fun getInputImageSideSize(): Int {
        return when (currentSettingsFields.modelType) {
            ModelType.LLAVA_1_5 -> 336
            ModelType.GEMMA_3 -> 896
            else -> throw IllegalArgumentException("Unsupported model type: ${currentSettingsFields.modelType}")
        }
    }

    private fun getProcessedImagesForModel(uris: List<Uri>): List<ETImage> {
        val imageList = mutableListOf<ETImage>()
        uris.forEach { uri ->
            imageList.add(ETImage(contentResolver, uri, getInputImageSideSize()))
        }
        return imageList
    }

    private val nutritionRepo by lazy { NutritionRepository(getApplication()) }
    private val profileStore by lazy { ProfileStore(getApplication()) }

    /**
     * The most recent meal answer. Drives the portion buttons and the Share button.
     * [adviceText] is the final advice (with Llama's tip once it arrives), without the disclaimer.
     */
    data class LastMeal(
        val header: String?,
        val items: List<MealCalculator.Item>,
        val unknownFood: PredictionDetail?,
        val question: String?,
        val extraNotes: List<String>,
        val tip: String?,
        val adviceText: String
    )

    var lastMeal by mutableStateOf<LastMeal?>(null)
        private set

    /** Set when a photo was shared into the app: send it as soon as it is analysed and a model is ready. */
    private var autoSendPending = false

    private fun addAssistantMessage(text: String) {
        _messages.add(Message(text, false, MessageType.TEXT, promptID))
        promptID++
    }

    /** Nutrition lines built in Kotlin from the table (never from Llama), scaled to the portion. */
    private fun mealCardText(header: String?, items: List<MealCalculator.Item>): String {
        val lines = mutableListOf<String>()
        header?.let { lines.add(it) }
        if (items.isEmpty()) lines.add("Nutrition data not available for this food.")
        items.forEach { lines.add(MealCalculator.line(it)) }
        if (items.size > 1) lines.add("Total for the meal: ${MealCalculator.describe(MealCalculator.total(items))}.")
        return lines.joinToString("\n")
    }

    /** Share-card content per nutrition card message id (filled in once the advice is final). */
    private val shareData = mutableMapOf<String, ShareCard.Data>()

    private fun shareDataOf(header: String?, items: List<MealCalculator.Item>, advice: String) = ShareCard.Data(
        title = MealCardData.splitHeader(header, items).first,
        lines = items.map { MealCalculator.line(it) },
        total = if (items.size > 1) "Total: ${MealCalculator.describe(MealCalculator.total(items))}" else null,
        advice = advice,
        disclaimer = SafetyFilter.DISCLAIMER
    )

    /**
     * Adds the colourful nutrition card (or a plain note when there is no nutrition data).
     * Returns the card message id, used to attach the share content later.
     */
    private fun addMealCard(header: String?, items: List<MealCalculator.Item>, advice: String): String {
        if (items.isEmpty()) {
            addAssistantMessage(mealCardText(header, items))
            return ""
        }
        val msg = Message(mealCardText(header, items), false, MessageType.MEAL, promptID).apply {
            meal = MealCardData.from(header, items)
        }
        _messages.add(msg)
        promptID++
        shareData[msg.id] = shareDataOf(header, items, advice)
        return msg.id
    }

    /** Share content for one nutrition card (the per-card share button). */
    fun shareDataFor(message: Message): ShareCard.Data? {
        shareData[message.id]?.let { return it }
        val card = message.meal ?: return null
        // Card restored from saved chat history: share its numbers without the advice.
        return ShareCard.Data(card.title, message.text.lines().filter { it.contains(" g): ") }, null, "", SafetyFilter.DISCLAIMER)
    }

    /**
     * Nutrition card, then the advice: allergy/vegetarian warnings, verdict, goal note,
     * lighter swap (all deterministic) and Llama's one-sentence tip, ending with the disclaimer.
     */
    private fun respondWithNutrition(
        header: String?,
        items: List<MealCalculator.Item>,
        unknownFood: PredictionDetail?,
        tipLabel: String,
        question: String?,
        extraNotes: List<String> = emptyList()
    ) {
        val profile = profileStore.get(ProfileStore.APP_USER)
        val advice = MealAdvisor.advise(items, nutritionRepo.getAllEntries(), profile, question, unknownFood, extraNotes)
        val cardId = addMealCard(header, items, advice.compose(null))
        val meal = LastMeal(header, items, unknownFood, question, extraNotes, tip = null, adviceText = advice.compose(null))
        lastMeal = meal

        if (!isModelReady || module == null) {
            addAssistantMessage(SafetyFilter.withDisclaimer(meal.adviceText))
            return
        }
        // The tip is not streamed: a "writing a tip" loader shows until the final advice is ready.
        runLlama(
            FoodPromptBuilder.buildPrompt(tipLabel, question, profile.promptContext()),
            hasImages = false,
            guardInput = question ?: tipLabel,
            showStreaming = false
        ) { raw ->
            val tip = FoodPromptBuilder.validateTip(raw)
            val text = advice.compose(tip)
            if (lastMeal === meal) lastMeal = meal.copy(tip = tip, adviceText = text)
            if (cardId.isNotEmpty()) shareData[cardId] = shareDataOf(header, items, text)
            SafetyFilter.withDisclaimer(text)
        }
    }

    /** One food (photo result or a picked guess); the caption may hold an amount or size word. */
    private fun respondAboutFood(detail: PredictionDetail, question: String?, showConfidence: Boolean, extraNotes: List<String> = emptyList()) {
        val choice = PortionAnalyser.resolve(question)
        val name = detail.label.replace('_', ' ')
        val header = if (showConfidence) "Detected food: $name (${(detail.confidence * 100).toInt()}% sure)" else "Food: $name"
        val items = listOfNotNull(detail.nutrition?.let { PortionAnalyser.item(it, choice) })
        respondWithNutrition(header, items, detail, detail.label, question, extraNotes)
    }

    /** One or more foods found in typed text; an amount or size word applies only when one food was named. */
    private fun respondAboutTypedFoods(foods: List<NutritionEntry>, text: String) {
        val choice = PortionAnalyser.resolve(text)
        val items = foods.map { if (foods.size == 1) PortionAnalyser.item(it, choice) else MealCalculator.Item(it) }
        val notes = if (foods.size > 1 && choice != PortionAnalyser.Choice.Typical) listOf(MULTI_FOOD_AMOUNT_NOTE) else emptyList()
        respondWithNutrition(
            header = null,
            items = items,
            unknownFood = null,
            tipLabel = foods.joinToString(" and ") { it.name },
            question = text,
            extraNotes = notes
        )
    }

    /** Portion button: show the last meal again at another size. Instant (no Llama); reuses the earlier tip. */
    fun resizeLastMeal(size: PortionAnalyser.Size) {
        val meal = lastMeal ?: return
        if (isGenerating || meal.items.isEmpty()) return
        val items = meal.items.map { MealCalculator.Item(it.entry, size = size) }
        _messages.add(Message("Portion: ${size.label}", true, MessageType.TEXT, promptID))
        promptID++
        val profile = profileStore.get(ProfileStore.APP_USER)
        val advice = MealAdvisor.advise(items, nutritionRepo.getAllEntries(), profile, meal.question, meal.unknownFood, meal.extraNotes)
        val text = advice.compose(meal.tip)
        addMealCard(meal.header, items, text)
        addAssistantMessage(SafetyFilter.withDisclaimer(text))
        lastMeal = meal.copy(items = items, adviceText = text)
    }

    /** What the top-bar Share button turns into an image card: the latest meal. */
    fun shareCardData(): ShareCard.Data? {
        val meal = lastMeal ?: return null
        if (meal.items.isEmpty()) return null
        return shareDataOf(meal.header, meal.items, meal.adviceText)
    }

    /** A photo shared into the app (e.g. from WhatsApp). Optional caption becomes the question. */
    fun receiveSharedImage(uri: Uri, caption: String?) {
        clearImages()
        if (!caption.isNullOrBlank()) inputText = caption.trim()
        autoSendPending = true
        addImage(uri)
    }

    /** Sends a shared photo once it has been analysed and the model is ready. */
    private fun maybeAutoSend() {
        if (!autoSendPending || isAnalyzingFood || !isModelReady || isGenerating || _selectedImages.isEmpty()) return
        autoSendPending = false
        viewModelScope.launch(Dispatchers.Main) { sendMessage() }
    }

    fun sendMessage() {
        val attachedImages = _selectedImages.toList()
        val typed = inputText.trim()
        val userTyped = typed.isNotEmpty()
        val rawPrompt = if (!userTyped && attachedImages.isNotEmpty()) "What are the nutrition values for this food image?" else typed

        if (rawPrompt.isEmpty()) return
        if (isGenerating) return
        // Wait until the photo has been checked before sending it.
        if (attachedImages.isNotEmpty() && isAnalyzingFood) return

        val currentFoodResult = if (attachedImages.isNotEmpty()) foodAnalysisResult else null
        val photoError = if (attachedImages.isNotEmpty()) foodAnalysisError else null

        for (imageURI in attachedImages) {
            _messages.add(Message(imageURI.toString(), true, MessageType.IMAGE, 0))
        }
        _messages.add(Message(rawPrompt, true, MessageType.TEXT, promptID))
        inputText = ""
        clearImages()
        showMediaSelector = false
        promptID++
        lastMeal = null

        // 1. Safety first: emergencies, medicine doses, diagnosis, harmful dieting.
        if (userTyped) {
            val safety = SafetyFilter.check(rawPrompt)
            if (safety.kind != SafetyFilter.Kind.OK) {
                pendingFoodChoices = null
                addAssistantMessage(SafetyFilter.withDisclaimer(safety.reply ?: SafetyFilter.MEDICAL_REFUSAL_REPLY))
                return
            }
            // Portion amounts like "0 g" or "20 kg" are rejected before anything else.
            val choice = PortionAnalyser.resolve(rawPrompt)
            if (choice is PortionAnalyser.Choice.Invalid) {
                addAssistantMessage(SafetyFilter.withDisclaimer(choice.reply))
                return
            }
        }

        // 2. Profile commands ("I'm allergic to nuts", "my goal is weight loss", "my profile").
        val confirmation = if (userTyped) profileStore.handle(ProfileStore.APP_USER, rawPrompt).second else null
        val searchText = if (confirmation != null) ProfileStore.withoutAllergenWords(rawPrompt) else rawPrompt
        if (confirmation != null) {
            addAssistantMessage(confirmation)
            if (attachedImages.isEmpty() && nutritionRepo.findInText(searchText).isEmpty()) return
        }

        // 3. The user is answering "which food is it?" from a previous photo.
        val pending = pendingFoodChoices
        if (pending != null && attachedImages.isEmpty()) {
            pendingFoodChoices = null
            val caption = pendingCaption
            pendingCaption = null
            val pick = rawPrompt.trimEnd('.').toIntOrNull()
            val chosen = if (pick != null && pick in 1..pending.size) {
                pending[pick - 1]
            } else {
                pending.firstOrNull { FoodMatcher.tokens(it.label) == FoodMatcher.tokens(rawPrompt) }
            }
            if (chosen != null) {
                respondAboutFood(chosen, question = caption, showConfidence = false)
                return
            }
            // Not a pick: fall through and treat it as a typed description.
        }

        // 4. Photo of a meal.
        if (attachedImages.isNotEmpty()) {
            val details = currentFoodResult?.details.orEmpty()
            val top = details.firstOrNull()
            val question = if (userTyped) rawPrompt else null
            val retryReply = currentFoodResult?.let { InputChecks.replyFor(it.outcome) }
            if (currentFoodResult == null || top == null || retryReply != null) {
                pendingFoodChoices = emptyList() // a typed description is welcome next
                addAssistantMessage(SafetyFilter.withDisclaimer(retryReply ?: photoError ?: InputChecks.NO_FOOD_REPLY))
                return
            }
            val outcome = currentFoodResult.outcome
            if (outcome == InputChecks.PhotoOutcome.CHOOSE) {
                pendingFoodChoices = details.take(3)
                pendingCaption = question
                addAssistantMessage(InputChecks.choiceText(details.map { it.label to it.confidence }))
                return
            }
            val second = details.getOrNull(1)
            val notes = if (second != null && second.confidence >= SECOND_FOOD_HINT) listOf(MULTI_FOOD_PHOTO_NOTE) else emptyList()
            respondAboutFood(top, question = question, showConfidence = true, extraNotes = notes)
            return
        }

        // 5. Text: foods we know get nutrition + advice + tip; anything else goes to Llama as a chat.
        val foods = nutritionRepo.findInText(searchText)
        if (foods.isNotEmpty()) {
            respondAboutTypedFoods(foods, rawPrompt)
            return
        }
        if (!isModelReady || module == null) {
            addAssistantMessage("Please load a model first (Settings > Load Model), then ask again.")
            return
        }
        val profileContext = profileStore.get(ProfileStore.APP_USER).promptContext()
        val chatPrompt = if (profileContext.isEmpty()) rawPrompt else "$rawPrompt\n($profileContext)"
        runLlama(chatPrompt, hasImages = false, guardInput = rawPrompt) { raw ->
            SafetyFilter.withDisclaimer(raw)
        }
    }

    /**
     * Runs Llama in the background and streams into a new assistant message.
     * [finish] turns the raw model output into the final text shown to the user.
     * With [showStreaming] false the bubble shows a loader until [finish] has run.
     */
    private fun runLlama(
        contextPrompt: String,
        hasImages: Boolean,
        guardInput: String,
        showStreaming: Boolean = true,
        finish: (String) -> String
    ) {
        Log.d("FoodPrompt", contextPrompt)
        val finalPrompt = if (currentSettingsFields.modelType == ModelType.LLAVA_1_5 && hasImages) {
            PromptFormat.getLlavaMultimodalUserPrompt().replace(PromptFormat.USER_PLACEHOLDER, contextPrompt)
        } else if (currentSettingsFields.modelType == ModelType.GEMMA_3 && hasImages) {
            PromptFormat.getGemmaMultimodalUserPrompt().replace(PromptFormat.USER_PLACEHOLDER, contextPrompt)
        } else {
            (if (shouldAddSystemPrompt) currentSettingsFields.getFormattedSystemPrompt() else "") +
                currentSettingsFields.getFormattedUserPrompt(contextPrompt, thinkMode)
        }
        shouldAddSystemPrompt = false

        resultMessage = Message("", false, MessageType.TEXT, promptID).apply { pending = !showStreaming }
        promptID++
        isInThinkingBlock = false
        _messages.add(resultMessage!!)

        executor.execute {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_MORE_FAVORABLE)
            ETLogging.getInstance().log("starting runnable generate()")
            isGenerating = true

            val generateStartTime = System.currentTimeMillis()
            if (ModelUtils.getModelCategory(
                    currentSettingsFields.modelType,
                    currentSettingsFields.backendType
                ) == ModelUtils.VISION_MODEL
            ) {
                if (currentSettingsFields.modelType == ModelType.VOXTRAL && audioFileToPrefill != null) {
                    prefillVoxtralAudio(audioFileToPrefill!!, finalPrompt)
                    audioFileToPrefill = null
                    module?.generate("", appSettings.maxSeqLen, this, false)
                } else {
                    module?.generate(finalPrompt, appSettings.maxSeqLen, this, false)
                }
            } else if (currentSettingsFields.modelType == ModelType.LLAMA_GUARD_3) {
                val guardPrompt = PromptFormat.getFormattedLlamaGuardPrompt(guardInput)
                module?.generate(guardPrompt, guardPrompt.length + 64, this, false)
            } else {
                ETLogging.getInstance().log("Running inference.. prompt=$finalPrompt")
                module?.generate(finalPrompt, appSettings.maxSeqLen, this, false)
            }

            val generateDuration = System.currentTimeMillis() - generateStartTime
            resultMessage?.let { msg ->
                msg.totalGenerationTime = generateDuration
                val index = _messages.indexOfLast { it === msg }
                if (index >= 0) {
                    msg.setText(finish(msg.text))
                    msg.pending = false
                    val updated = msg.copy()
                    _messages[index] = updated
                    resultMessage = updated
                }
            }
            isGenerating = false
            ETLogging.getInstance().log("Inference completed")
        }
    }

    fun stopGeneration() {
        Log.i("ChatViewModel", "stopGeneration called")
        module?.stop()
    }

    override fun generateBlocking(prompt: String): String {
        val latch = java.util.concurrent.CountDownLatch(1)
        val sb = StringBuilder()
        var completed = false

        val callback = object : org.pytorch.executorch.extension.llm.LlmCallback {
            override fun onResult(result: String) {
                if (result == PromptFormat.getStopToken(currentSettingsFields.modelType)) {
                    module?.stop()
                    if (!completed) {
                        completed = true
                        latch.countDown()
                    }
                    return
                }
                val processed = PromptFormat.replaceSpecialToken(currentSettingsFields.modelType, result)
                if (processed != "<think>" && processed != "</think>") {
                    sb.append(processed)
                }
            }
        }

        isGenerating = true
        executor.execute {
            try {
                val finalPrompt = if (currentSettingsFields.modelType == ModelType.LLAMA_3 || currentSettingsFields.modelType == ModelType.QWEN_3 || currentSettingsFields.modelType == ModelType.GEMMA_3) {
                    (if (shouldAddSystemPrompt) currentSettingsFields.getFormattedSystemPrompt() else "") +
                            currentSettingsFields.getFormattedUserPrompt(prompt, thinkMode)
                } else {
                    prompt
                }
                shouldAddSystemPrompt = false
                module?.generate(finalPrompt, appSettings.maxSeqLen, callback, false)
            } catch (e: Exception) {
                Log.e("ChatViewModel", "Blocking generation error: ${e.message}", e)
            } finally {
                if (!completed) {
                    completed = true
                    latch.countDown()
                }
                isGenerating = false
            }
        }

        latch.await(60, java.util.concurrent.TimeUnit.SECONDS)
        return sb.toString().trim()
    }

    private fun prefillVoxtralAudio(audioFeaturePath: String, textPrompt: String) {
        try {
            val byteData = Files.readAllBytes(Paths.get(audioFeaturePath))
            val buffer = ByteBuffer.wrap(byteData).order(ByteOrder.LITTLE_ENDIAN)
            val floatCount = byteData.size / java.lang.Float.BYTES
            val floats = FloatArray(floatCount)

            for (i in 0 until floatCount) {
                floats[i] = buffer.float
            }
            val bins = 128
            val frames = 3000
            val batchSize = floatCount / (bins * frames)
            val preAudioPrompt = "<s>[INST][BEGIN_AUDIO]"
            val postAudioPrompt = "$textPrompt[/INST]"
            ETLogging.getInstance().log("Voxtral prefill pre-audio prompt: $preAudioPrompt")
            module?.prefillPrompt(preAudioPrompt)
            module?.prefillAudio(floats, batchSize, bins, frames)
            ETLogging.getInstance().log("Voxtral prefill post-audio prompt: $postAudioPrompt")
            module?.prefillPrompt(postAudioPrompt)
        } catch (e: IOException) {
            Log.e("AudioPrefill", "Audio file error")
        }
    }

    override fun onCleared() {
        super.onCleared()
    }

    fun dismissModelLoadErrorDialog() {
        showModelLoadErrorDialog = false
    }

    fun addSystemMessage(text: String) {
        if (!isDuplicateSystemMessage(text)) {
            _messages.add(Message(text, false, MessageType.SYSTEM, 0))
        }
    }

    private fun isDuplicateSystemMessage(text: String): Boolean {
        if (_messages.isEmpty()) return false
        val lastMessage = _messages.last()
        return lastMessage.messageType == MessageType.SYSTEM && text == lastMessage.text
    }

    // LlmCallback implementation
    override fun onResult(result: String) {
        var processedResult = result

        if (processedResult == PromptFormat.getStopToken(currentSettingsFields.modelType)) {
            module?.stop()
            return
        }

        // Thinking mode state machine: intercept <think> / </think> tags
        if (processedResult == "<think>") {
            isInThinkingBlock = true
            return
        }
        if (processedResult == "</think>") {
            isInThinkingBlock = false
            return
        }

        processedResult = PromptFormat.replaceSpecialToken(currentSettingsFields.modelType, processedResult)

        if (currentSettingsFields.modelType == ModelType.LLAMA_3 &&
            processedResult == "<|start_header_id|>"
        ) {
            sawStartHeaderId = true
        }
        if (currentSettingsFields.modelType == ModelType.LLAMA_3 &&
            processedResult == "<|end_header_id|>"
        ) {
            sawStartHeaderId = false
            return
        }
        if (sawStartHeaderId) {
            return
        }

        if (isInThinkingBlock) {
            // Skip leading newlines in thinking content
            val keepThinking = !(processedResult == "\n" || processedResult == "\n\n") ||
                    resultMessage?.thinkingContent?.isNotEmpty() == true
            if (keepThinking) {
                resultMessage?.appendThinkingText(processedResult)
            }
        } else {
            val keepResult = !(processedResult == "\n" || processedResult == "\n\n") ||
                    resultMessage?.text?.isNotEmpty() == true
            if (keepResult) {
                resultMessage?.appendText(processedResult)
            }
        }

        // Create a new Message reference to trigger recomposition under Compose strong
        // skipping mode, which compares unstable parameters by reference equality (===).
        val index = _messages.indexOfLast { it === resultMessage }
        if (index >= 0) {
            val updated = resultMessage!!.copy()
            _messages[index] = updated
            resultMessage = updated
        }
    }

    override fun onStats(stats: String) {
        resultMessage?.let { msg ->
            var tps = 0f
            try {
                val jsonObject = JSONObject(stats)
                val numGeneratedTokens = jsonObject.getInt("generated_tokens")
                val inferenceEndMs = jsonObject.getInt("inference_end_ms")
                val promptEvalEndMs = jsonObject.getInt("prompt_eval_end_ms")
                tps = numGeneratedTokens.toFloat() / (inferenceEndMs - promptEvalEndMs) * 1000
            } catch (e: JSONException) {
                Log.e("LLM", "Error parsing JSON: ${e.message}")
            }
            msg.tokensPerSecond = tps
            // Create a new reference to trigger recomposition under strong skipping mode
            val index = _messages.indexOfLast { it === msg }
            if (index >= 0) {
                val updated = msg.copy()
                _messages[index] = updated
                resultMessage = updated
            }
        }
    }

    companion object {
        private const val MAX_NUM_OF_IMAGES = 5
    }
}
