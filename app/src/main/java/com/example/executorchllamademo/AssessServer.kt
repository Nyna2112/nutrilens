package com.example.executorchllamademo

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import fi.iki.elonen.NanoHTTPD
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

interface AssessModelAccessor {
    val isModelReady: Boolean
    val isGenerating: Boolean
    fun generateBlocking(prompt: String): String
}

class AndroidTempFileManager(private val cacheDir: File) : NanoHTTPD.TempFileManager {
    private val tempFiles = ArrayList<NanoHTTPD.TempFile>()

    init {
        if (!cacheDir.exists()) {
            cacheDir.mkdirs()
        }
    }

    override fun createTempFile(filenameHint: String?): NanoHTTPD.TempFile {
        val tempFile = NanoHTTPD.DefaultTempFile(cacheDir)
        tempFiles.add(tempFile)
        return tempFile
    }

    override fun clear() {
        for (file in tempFiles) {
            try {
                file.delete()
            } catch (ignored: Exception) {}
        }
        tempFiles.clear()
    }
}

class AndroidTempFileManagerFactory(private val cacheDir: File) : NanoHTTPD.TempFileManagerFactory {
    override fun create(): NanoHTTPD.TempFileManager {
        return AndroidTempFileManager(cacheDir)
    }
}

/**
 * Local HTTP API used by the WhatsApp relay (reached via `adb forward tcp:8080 tcp:8080`).
 *
 * Every reply has a "status":
 *  - "ok"       normal answer (reply + optional nutrition)
 *  - "choose"   photo confidence below 60%: "candidates" holds the top guesses for the user to pick
 *  - "urgent"   emergency words found: reply points to emergency services
 *  - "refused"  medicine dose / diagnosis / harmful dieting: safe refusal
 *  - "error"    bad input: "reply" explains what to do
 */
class AssessServer(
    private val context: Context,
    private val modelAccessor: AssessModelAccessor
) : NanoHTTPD("127.0.0.1", 8080) {

    companion object {
        private const val TAG = "AssessServer"
        const val MAX_IMAGE_BYTES = 10L * 1024 * 1024
        const val MAX_TEXT_CHARS = 300
    }

    private val nutritionRepo by lazy { NutritionRepository(context) }

    init {
        setTempFileManagerFactory(AndroidTempFileManagerFactory(context.cacheDir))
    }

    override fun serve(session: IHTTPSession): Response {
        return try {
            Log.i(TAG, "Request: ${session.method} ${session.uri}")
            when {
                session.uri == "/health" && session.method == Method.GET -> json(
                    Response.Status.OK,
                    JSONObject().put("status", "ok").put("model_loaded", modelAccessor.isModelReady)
                )
                session.method != Method.POST -> notFound()
                session.uri == "/describe" -> withModel { handleDescribe(readJsonBody(session)) }
                session.uri == "/food" -> withModel { handleFood(readJsonBody(session)) }
                session.uri == "/assess" -> withModel { handleAssess(session) }
                else -> notFound()
            }
        } catch (t: Throwable) {
            Log.e(TAG, "serve failed", t)
            json(Response.Status.INTERNAL_ERROR, JSONObject().put("status", "error").put("error", t.message ?: "internal"))
        }
    }

    // ---- Endpoints ----

    /** Text message from the user. */
    private fun handleDescribe(body: JSONObject): Response {
        val text = body.optString("text", "").trim().take(MAX_TEXT_CHARS)
        if (text.isEmpty()) return userError("Please type a question about your food or send a meal photo.")

        safetyResponse(text)?.let { return it }

        val foods = nutritionRepo.findInText(text)
        val top = foods.firstOrNull()
        val conditionNote = conditionNote(text)

        val reply = if (top != null) {
            val detail = PredictionDetail(top.name, 1f, top)
            joinReply(FoodPromptBuilder.buildVerdict(detail) + conditionNote, generateTip(top.name, text))
        } else {
            // No known food: free answer from Llama, kept short.
            val prompt = "Answer this food or nutrition question in at most 3 short, friendly sentences. " +
                "Do not give medicine doses and do not diagnose any illness. Question: \"${text.replace("\"", " ")}\""
            val answer = modelAccessor.generateBlocking(prompt).trim().take(600)
            joinReply(answer.ifEmpty { "Sorry, I couldn't come up with an answer. Please try asking in a different way." }, conditionNote.trim())
        }

        val result = okResult(reply)
            .put("foods_found", JSONArray(foods.map { it.name }))
            .put("nutrition", top?.let { nutritionJson(it) } ?: JSONObject.NULL)
        return json(Response.Status.OK, result)
    }

    /** User picked one of the photo guesses (or named the food). */
    private fun handleFood(body: JSONObject): Response {
        val label = body.optString("label", "").trim()
        if (label.isEmpty()) return userError("Please tell me which food it is.")
        val question = body.optString("question", "").trim().take(MAX_TEXT_CHARS)
        if (question.isNotEmpty()) safetyResponse(question)?.let { return it }

        val nutrition = nutritionRepo.getNutrition(label) ?: nutritionRepo.findInText(label).firstOrNull()
        return json(Response.Status.OK, foodResult(PredictionDetail(label, 1f, nutrition), question))
    }

    /** Meal photo (multipart field "image"), optional "question" caption. */
    private fun handleAssess(session: IHTTPSession): Response {
        val files = HashMap<String, String>()
        try {
            session.parseBody(files)
        } catch (e: Exception) {
            Log.e(TAG, "Error parsing body: ${e.message}", e)
            return userError("I couldn't read that upload. Please send the photo again.", Response.Status.BAD_REQUEST)
        }
        @Suppress("DEPRECATION")
        val question = (session.parms["question"] ?: "").trim().take(MAX_TEXT_CHARS)

        // Safety check on the caption comes before anything else.
        if (question.isNotEmpty()) safetyResponse(question)?.let { return it }

        val uploadedPath = files["image"] ?: files["file"] ?: files.values.firstOrNull()
            ?: return userError("Please attach a meal photo.", Response.Status.BAD_REQUEST)
        val upload = File(uploadedPath)
        if (upload.length() == 0L) return userError("That file is empty. Please send the photo again.", Response.Status.BAD_REQUEST)
        if (upload.length() > MAX_IMAGE_BYTES) return userError("That file is too large (over 10 MB). Please send a smaller photo.", Response.Status.BAD_REQUEST)

        var bitmap: Bitmap? = null
        try {
            bitmap = decodeDownsampled(upload, 1024)
                ?: return userError("That doesn't look like a photo I can open. Please send a JPG or PNG image.", Response.Status.BAD_REQUEST)

            val predictions = FoodClassifier(context).use { it.classify(bitmap, 3) }
            val details = predictions.map { PredictionDetail(it.label, it.confidence, nutritionRepo.getNutrition(it.label)) }
            val top = details.firstOrNull()
            Log.i(TAG, "classified: ${details.map { "${it.label} ${(it.confidence * 100).toInt()}%" }}")

            val foodsJson = JSONArray(details.map { JSONObject().put("label", it.label).put("confidence", it.confidence.toDouble()) })

            if (FoodPromptBuilder.needsChoice(top)) {
                val result = JSONObject()
                    .put("status", "choose")
                    .put("candidates", foodsJson)
                    .put("question", question)
                    .put("disclaimer", SafetyFilter.DISCLAIMER)
                return json(Response.Status.OK, result)
            }
            return json(Response.Status.OK, foodResult(top!!, question).put("foods", foodsJson))
        } finally {
            bitmap?.recycle()
        }
    }

    // ---- Shared building blocks ----

    /** Nutrition + deterministic verdict + validated Llama tip. */
    private fun foodResult(detail: PredictionDetail, question: String): JSONObject {
        val verdict = FoodPromptBuilder.buildVerdict(detail) + conditionNote(question)
        val reply = joinReply(verdict, generateTip(detail.label, question.ifEmpty { null }))
        return okResult(reply)
            .put("food", detail.label)
            .put("confidence", detail.confidence.toDouble())
            .put("nutrition", detail.nutrition?.let { nutritionJson(it) } ?: JSONObject.NULL)
    }

    private fun generateTip(label: String, question: String?): String? {
        Log.i(TAG, "step: llama started")
        val raw = modelAccessor.generateBlocking(FoodPromptBuilder.buildPrompt(label, question))
        Log.i(TAG, "step: llama finished")
        return FoodPromptBuilder.validateTip(raw)
    }

    private fun safetyResponse(text: String): Response? {
        val safety = SafetyFilter.check(text)
        if (safety.kind == SafetyFilter.Kind.OK) return null
        val status = if (safety.kind == SafetyFilter.Kind.URGENT) "urgent" else "refused"
        val result = JSONObject()
            .put("status", status)
            .put("urgent", safety.kind == SafetyFilter.Kind.URGENT)
            .put("reply", safety.reply)
            .put("disclaimer", SafetyFilter.DISCLAIMER)
        return json(Response.Status.OK, result)
    }

    private fun conditionNote(text: String): String =
        if (text.isNotEmpty() && SafetyFilter.mentionsCondition(text)) " ${SafetyFilter.CONDITION_NOTE}" else ""

    private fun joinReply(first: String, second: String?): String =
        listOf(first.trim(), second?.trim().orEmpty()).filter { it.isNotEmpty() }.joinToString(" ")

    private fun okResult(reply: String): JSONObject =
        JSONObject().put("status", "ok").put("urgent", false).put("reply", reply).put("disclaimer", SafetyFilter.DISCLAIMER)

    /** Values per 100 g, plus portion_g so callers can scale. */
    private fun nutritionJson(n: NutritionEntry): JSONObject = JSONObject().apply {
        put("name", n.name)
        put("calories", n.calories.toDouble())
        put("protein", n.protein.toDouble())
        put("carbs", n.carbs.toDouble())
        put("fat", n.fat.toDouble())
        if (n.fiber != null) put("fiber", n.fiber.toDouble())
        if (n.sugar != null) put("sugar", n.sugar.toDouble())
        if (n.sodiumMg != null) put("sodium_mg", n.sodiumMg.toDouble())
        put("portion_g", n.portionG.toDouble())
    }

    private fun decodeDownsampled(file: File, maxDim: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= maxDim && bounds.outHeight / (sample * 2) >= maxDim) sample *= 2
        return BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    private fun readJsonBody(session: IHTTPSession): JSONObject {
        val length = session.headers["content-length"]?.toIntOrNull() ?: 0
        if (length <= 0) return JSONObject()
        val bytes = ByteArray(length)
        var read = 0
        while (read < length) {
            val n = session.inputStream.read(bytes, read, length - read)
            if (n <= 0) break
            read += n
        }
        return try { JSONObject(String(bytes, 0, read, Charsets.UTF_8)) } catch (e: Exception) { JSONObject() }
    }

    private inline fun withModel(block: () -> Response): Response {
        if (!modelAccessor.isModelReady) {
            return json(Response.Status.SERVICE_UNAVAILABLE, JSONObject().put("status", "error").put("error", "model_not_loaded"))
        }
        if (modelAccessor.isGenerating) {
            return json(Response.Status.TOO_MANY_REQUESTS, JSONObject().put("status", "error").put("error", "busy"))
        }
        return block()
    }

    private fun userError(message: String, status: Response.Status = Response.Status.OK): Response =
        json(status, JSONObject().put("status", "error").put("reply", message).put("disclaimer", SafetyFilter.DISCLAIMER))

    private fun notFound(): Response =
        json(Response.Status.NOT_FOUND, JSONObject().put("status", "error").put("error", "not_found"))

    private fun json(status: Response.Status, body: JSONObject): Response =
        newFixedLengthResponse(status, "application/json", body.toString())
}
