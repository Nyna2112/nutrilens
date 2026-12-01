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
 *  - "ok"       normal answer: "reply", plus "items" (one per food, with portion) and "total" for 2+ foods
 *  - "choose"   photo confidence below 60%: "candidates" holds the top guesses for the user to pick
 *  - "retry"    photo too dark / too bright / blurry / no food found ("reason"); "reply" says what to do
 *  - "urgent"   emergency words found: reply points to emergency services
 *  - "refused"  medicine dose / diagnosis / harmful dieting: safe refusal
 *  - "error"    bad input (empty file, not an image, 0 g portion...): "reply" explains what to do
 */
class AssessServer(
    private val context: Context,
    private val modelAccessor: AssessModelAccessor
) : NanoHTTPD("127.0.0.1", 8080) {

    companion object {
        private const val TAG = "AssessServer"
        const val MAX_TEXT_CHARS = 300
        /** A second photo guess at least this strong hints there may be more than one food. */
        const val SECOND_FOOD_HINT = 0.20f
        const val LARGE_PORTION_NOTE = "That is a very large portion, so consider sharing it or saving some for later."
        const val MULTI_FOOD_PHOTO_NOTE =
            "If your plate has more than one food, type them (for example \"rice and dal\") for a full breakdown."
        const val MULTI_FOOD_AMOUNT_NOTE =
            "I used typical portions for each food. Send one food with its amount (for example \"200 g rice\") to use your own amount."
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
        val portion = InputChecks.parsePortion(text)
        if (portion is InputChecks.Portion.Invalid) return userError(portion.reply)

        val foods = nutritionRepo.findInText(text)
        val conditionNote = conditionNote(text)

        if (foods.isEmpty()) {
            // No known food: free answer from Llama, kept short.
            val prompt = "Answer this food or nutrition question in at most 3 short, friendly sentences. " +
                "Do not give medicine doses and do not diagnose any illness. Question: \"${text.replace("\"", " ")}\""
            val answer = modelAccessor.generateBlocking(prompt).trim().take(600)
            val reply = joinReply(answer.ifEmpty { "Sorry, I couldn't come up with an answer. Please try asking in a different way." }, conditionNote)
            return json(Response.Status.OK, okResult(reply).put("items", JSONArray()))
        }

        val valid = portion as? InputChecks.Portion.Valid
        val items = foods.map { MealCalculator.Item(it, if (foods.size == 1) valid?.grams else null) }
        val notes = mutableListOf<String>()
        if (valid != null && foods.size == 1 && valid.veryLarge) notes.add(LARGE_PORTION_NOTE)
        if (valid != null && foods.size > 1) notes.add(MULTI_FOOD_AMOUNT_NOTE)

        val verdicts = items.joinToString(" ") {
            FoodPromptBuilder.buildVerdict(PredictionDetail(it.entry.name, 1f, it.entry), it.portionGrams)
        }
        val tip = generateTip(foods.joinToString(" and ") { it.name }, text)
        val reply = joinReply(verdicts + conditionNote, tip, *notes.toTypedArray())

        return json(Response.Status.OK, mealResult(reply, items))
    }

    /** User picked one of the photo guesses (or named the food). */
    private fun handleFood(body: JSONObject): Response {
        val label = body.optString("label", "").trim()
        if (label.isEmpty()) return userError("Please tell me which food it is.")
        val question = body.optString("question", "").trim().take(MAX_TEXT_CHARS)
        if (question.isNotEmpty()) safetyResponse(question)?.let { return it }
        val portion = InputChecks.parsePortion(question)
        if (portion is InputChecks.Portion.Invalid) return userError(portion.reply)

        val nutrition = nutritionRepo.getNutrition(label) ?: nutritionRepo.findInText(label).firstOrNull()
        return json(Response.Status.OK, foodResult(label, 1f, nutrition, question, portion as? InputChecks.Portion.Valid))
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

        // Cheap checks first: caption safety, caption portion, file size.
        if (question.isNotEmpty()) safetyResponse(question)?.let { return it }
        val portion = InputChecks.parsePortion(question)
        if (portion is InputChecks.Portion.Invalid) return userError(portion.reply)

        val uploadedPath = files["image"] ?: files["file"] ?: files.values.firstOrNull()
            ?: return userError("Please attach a meal photo.", Response.Status.BAD_REQUEST)
        val upload = File(uploadedPath)
        InputChecks.checkFileSize(upload.length())?.let { return userError(it, Response.Status.BAD_REQUEST) }

        var bitmap: Bitmap? = null
        try {
            bitmap = decodeDownsampled(upload, 1024)
                ?: return userError(InputChecks.NOT_IMAGE_REPLY, Response.Status.BAD_REQUEST)

            val quality = InputChecks.measure(bitmap)
            val classification = FoodClassifier(context).use { it.classifyDetailed(bitmap, 3) }
            val details = classification.predictions.map {
                PredictionDetail(it.label, it.confidence, nutritionRepo.getNutrition(it.label))
            }
            val top = details.firstOrNull()
            val outcome = InputChecks.photoOutcome(quality, top?.confidence, classification.backgroundScore)
            Log.i(
                TAG,
                "photo: brightness=${"%.1f".format(quality.brightness)} sharpness=${"%.1f".format(quality.sharpness)} " +
                    "background=${"%.2f".format(classification.backgroundScore)} outcome=$outcome " +
                    "guesses=${details.map { "${it.label} ${(it.confidence * 100).toInt()}%" }}"
            )

            val foodsJson = JSONArray(details.map { JSONObject().put("label", it.label).put("confidence", it.confidence.toDouble()) })
            // Scores behind the decision, for tuning and the technical report (the relay ignores them).
            val checks = JSONObject()
                .put("brightness", Math.round(quality.brightness * 10) / 10.0)
                .put("sharpness", Math.round(quality.sharpness * 10) / 10.0)
                .put("background", classification.backgroundScore.toDouble())
                .put("outcome", outcome.name.lowercase())

            InputChecks.replyFor(outcome)?.let { reply ->
                val result = JSONObject()
                    .put("status", "retry")
                    .put("reason", outcome.name.lowercase())
                    .put("reply", reply)
                    .put("disclaimer", SafetyFilter.DISCLAIMER)
                    .put("foods", foodsJson)
                    .put("checks", checks)
                return json(Response.Status.OK, result)
            }
            if (outcome == InputChecks.PhotoOutcome.CHOOSE || outcome == InputChecks.PhotoOutcome.UNRECOGNISED) {
                val result = JSONObject()
                    .put("status", "choose")
                    .put("unsure", outcome == InputChecks.PhotoOutcome.UNRECOGNISED)
                    .put("reply", InputChecks.choiceText(details.map { it.label to it.confidence }, outcome))
                    .put("candidates", foodsJson)
                    .put("question", question)
                    .put("disclaimer", SafetyFilter.DISCLAIMER)
                    .put("checks", checks)
                return json(Response.Status.OK, result)
            }

            val result = foodResult(top!!.label, top.confidence, top.nutrition, question, portion as? InputChecks.Portion.Valid)
            val second = details.getOrNull(1)
            if (second != null && second.confidence >= SECOND_FOOD_HINT) {
                result.put("reply", joinReply(result.getString("reply"), MULTI_FOOD_PHOTO_NOTE))
            }
            return json(Response.Status.OK, result.put("foods", foodsJson).put("checks", checks))
        } finally {
            bitmap?.recycle()
        }
    }

    // ---- Shared building blocks ----

    /** One food: nutrition for the portion + deterministic verdict + validated Llama tip. */
    private fun foodResult(
        label: String,
        confidence: Float,
        nutrition: NutritionEntry?,
        question: String,
        portion: InputChecks.Portion.Valid?
    ): JSONObject {
        val detail = PredictionDetail(label, confidence, nutrition)
        val notes = mutableListOf<String>()
        if (portion != null && portion.veryLarge) notes.add(LARGE_PORTION_NOTE)
        val verdict = FoodPromptBuilder.buildVerdict(detail, portion?.grams ?: nutrition?.portionG?.toDouble()) + conditionNote(question)
        val reply = joinReply(verdict, generateTip(label, question.ifEmpty { null }), *notes.toTypedArray())
        val items = listOfNotNull(nutrition?.let { MealCalculator.Item(it, portion?.grams) })
        return mealResult(reply, items)
            .put("food", label)
            .put("confidence", confidence.toDouble())
    }

    /** "items": one entry per food (per-100 g values + the portion used + scaled values); "total" for 2+ foods. */
    private fun mealResult(reply: String, items: List<MealCalculator.Item>): JSONObject {
        val itemsJson = JSONArray(items.map { item ->
            val t = MealCalculator.scaled(item.entry, item.portionGrams)
            JSONObject()
                .put("name", item.entry.name)
                .put("portion_g", item.portionGrams)
                .put("portion_source", if (item.userGiven) "user" else "typical")
                .put("per_100g", nutritionJson(item.entry))
                .put("portion_nutrition", totalsJson(t))
        })
        val result = okResult(reply)
            .put("items", itemsJson)
            .put("nutrition", items.firstOrNull()?.let { nutritionJson(it.entry) } ?: JSONObject.NULL)
        if (items.size > 1) result.put("total", totalsJson(MealCalculator.total(items)))
        return result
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

    private fun joinReply(vararg parts: String?): String =
        parts.mapNotNull { it?.trim() }.filter { it.isNotEmpty() }.joinToString(" ")

    private fun okResult(reply: String): JSONObject =
        JSONObject().put("status", "ok").put("urgent", false).put("reply", reply).put("disclaimer", SafetyFilter.DISCLAIMER)

    private fun totalsJson(t: MealCalculator.Totals): JSONObject = JSONObject()
        .put("calories", Math.round(t.calories).toDouble())
        .put("protein", MealCalculator.num(t.protein).toDouble())
        .put("carbs", MealCalculator.num(t.carbs).toDouble())
        .put("fat", MealCalculator.num(t.fat).toDouble())
        .put("fiber", MealCalculator.num(t.fiber).toDouble())

    /** Values per 100 g, plus the typical portion_g. */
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
