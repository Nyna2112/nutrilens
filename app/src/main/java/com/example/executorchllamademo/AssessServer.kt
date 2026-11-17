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

class AssessServer(
    private val context: Context,
    private val modelAccessor: AssessModelAccessor
) : NanoHTTPD("127.0.0.1", 8080) {

    init {
        setTempFileManagerFactory(AndroidTempFileManagerFactory(context.cacheDir))
    }

    override fun serve(session: IHTTPSession): Response {
        try {
            Log.i("AssessServer", "step: received")
            val uri = session.uri
            val method = session.method

            Log.i("AssessServer", "Request: $method $uri")

            if (uri == "/health" && method == Method.GET) {
                val json = JSONObject().apply {
                    put("status", "ok")
                    put("model_loaded", modelAccessor.isModelReady)
                }
                return newFixedLengthResponse(Response.Status.OK, "application/json", json.toString())
            }

            if (uri == "/assess" && method == Method.POST) {
                if (!modelAccessor.isModelReady) {
                    return newFixedLengthResponse(Response.Status.SERVICE_UNAVAILABLE, "application/json", "{\"error\":\"model_not_loaded\"}")
                }
                if (modelAccessor.isGenerating) {
                    return newFixedLengthResponse(Response.Status.TOO_MANY_REQUESTS, "application/json", "{\"error\":\"busy\"}")
                }

                val files = HashMap<String, String>()
                val bodyParams = HashMap<String, String>()
                try {
                    session.parseBody(files)
                    bodyParams.putAll(session.parms)
                } catch (e: Exception) {
                    Log.e("AssessServer", "Error parsing body: ${e.message}", e)
                    return newFixedLengthResponse(Response.Status.BAD_REQUEST, "application/json", "{\"error\":\"Invalid multipart body\"}")
                }

                var tempFile: File? = null
                var bitmap: Bitmap? = null
                try {
                    val uploadedFilePath = files["image"] ?: files["file"] ?: files.values.firstOrNull()
                    if (uploadedFilePath == null) {
                        return newFixedLengthResponse(Response.Status.BAD_REQUEST, "application/json", "{\"error\":\"Missing image file\"}")
                    }
                    val srcFile = File(uploadedFilePath)
                    tempFile = File.createTempFile("assess_", ".jpg", context.cacheDir)
                    srcFile.copyTo(tempFile, overwrite = true)
                    Log.i("AssessServer", "step: file saved")

                    // Decode with BitmapFactory.Options and inSampleSize so longest side is at most 1024 px
                    val options = BitmapFactory.Options().apply {
                        inJustDecodeBounds = true
                    }
                    BitmapFactory.decodeFile(tempFile.absolutePath, options)
                    var inSampleSize = 1
                    val height = options.outHeight
                    val width = options.outWidth
                    val maxDim = 1024
                    if (height > maxDim || width > maxDim) {
                        val halfHeight = height / 2
                        val halfWidth = width / 2
                        while ((halfHeight / inSampleSize) >= maxDim && (halfWidth / inSampleSize) >= maxDim) {
                            inSampleSize *= 2
                        }
                    }
                    options.inJustDecodeBounds = false
                    options.inSampleSize = inSampleSize
                    bitmap = BitmapFactory.decodeFile(tempFile.absolutePath, options)
                    if (bitmap == null) {
                        return newFixedLengthResponse(Response.Status.BAD_REQUEST, "application/json", "{\"error\":\"Invalid image\"}")
                    }
                    Log.i("AssessServer", "step: decoded")

                    val classifier = FoodClassifier(context)
                    val predictions = classifier.use { it.classify(bitmap, 3) }
                    val topPrediction = predictions.firstOrNull()
                    Log.i("AssessServer", "step: classified")

                    val nutritionRepo = NutritionRepository(context)
                    val topNutrition = topPrediction?.let { nutritionRepo.getNutrition(it.label) }
                    Log.i("AssessServer", "step: nutrition")

                    val foodsJson = JSONArray()
                    predictions.forEach { p ->
                        val obj = JSONObject()
                        obj.put("label", p.label)
                        obj.put("confidence", p.confidence.toDouble())
                        foodsJson.put(obj)
                    }

                    if (topPrediction == null || topPrediction.confidence < 0.25f) {
                        val jsonResponse = JSONObject().apply {
                            put("foods", foodsJson)
                            put("nutrition", JSONObject.NULL)
                            put("reply", "")
                            put("disclaimer", "This is general guidance, not medical advice.")
                            put("needs_description", true)
                        }
                        return newFixedLengthResponse(Response.Status.OK, "application/json", jsonResponse.toString())
                    }

                    val topDetail = PredictionDetail(topPrediction.label, topPrediction.confidence, topNutrition)
                    val prompt = FoodPromptBuilder.buildPrompt(topDetail)

                    Log.i("AssessServer", "step: llama started")
                    val rawReply = modelAccessor.generateBlocking(prompt)
                    val tip = FoodPromptBuilder.validateTip(rawReply)
                    val verdict = FoodPromptBuilder.buildVerdict(topDetail)
                    val reply = if (tip != null) "$verdict $tip" else verdict
                    Log.i("AssessServer", "step: llama finished")

                    val nutritionObj = if (topNutrition != null) {
                        JSONObject().apply {
                            put("name", topNutrition.name)
                            put("calories", topNutrition.calories)
                            put("protein", topNutrition.protein.toDouble())
                            put("carbs", topNutrition.carbs.toDouble())
                            put("fat", topNutrition.fat.toDouble())
                            if (topNutrition.fiber != null) put("fiber", topNutrition.fiber.toDouble())
                            if (topNutrition.sugar != null) put("sugar", topNutrition.sugar.toDouble())
                            if (topNutrition.sodiumMg != null) put("sodium_mg", topNutrition.sodiumMg.toDouble())
                            put("portion_g", topNutrition.portionG)
                        }
                    } else {
                        JSONObject.NULL
                    }

                    val jsonResponse = JSONObject().apply {
                        put("foods", foodsJson)
                        put("nutrition", nutritionObj)
                        put("reply", reply)
                        put("disclaimer", "This is general guidance, not medical advice.")
                        put("needs_description", false)
                    }
                    return newFixedLengthResponse(Response.Status.OK, "application/json", jsonResponse.toString())

                } finally {
                    bitmap?.recycle()
                    tempFile?.delete()
                }
            }

            return newFixedLengthResponse(Response.Status.NOT_FOUND, "application/json", "{\"error\":\"Not found\"}")

        } catch (t: Throwable) {
            Log.e("AssessServer", "serve failed", t)
            return newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "application/json", "{\"error\":\"${t.message}\"}")
        }
    }
}
