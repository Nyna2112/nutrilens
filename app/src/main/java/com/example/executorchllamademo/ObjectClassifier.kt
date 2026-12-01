package com.example.executorchllamademo

import android.content.Context
import android.graphics.Bitmap
import org.tensorflow.lite.Interpreter
import java.io.Closeable
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

/**
 * General object model (MobileNet v1 quantized, ImageNet, from Google's TensorFlow storage),
 * used ONLY as a food / non-food check. The object's name is never shown to the user.
 *
 * Call off the main thread.
 */
class ObjectClassifier(context: Context) : Closeable {

    private val interpreter: Interpreter
    private val foodIndices: IntArray
    private val labels: List<String>

    init {
        val app = context.applicationContext
        interpreter = Interpreter(loadModel(app, "object_classifier.tflite"))
        labels = app.assets.open("object_labels.txt").bufferedReader(Charsets.UTF_8).use { it.readLines() }
        require(labels.size == 1001) { "Expected 1001 object labels, found ${labels.size}" }
        foodIndices = FoodScenes.indicesIn(labels)
    }

    /** [foodScore]: food-related classes in total (0..1). [top]: strongest classes, for tuning logs only. */
    data class Result(val foodScore: Float, val top: List<Pair<String, Float>>)

    /** Sum of the probabilities of food-related classes (0..1). */
    fun foodScore(bitmap: Bitmap): Float = analyse(bitmap).foodScore

    fun analyse(bitmap: Bitmap): Result {
        val resized = Bitmap.createScaledBitmap(bitmap, 224, 224, true)
        try {
            val input = ByteBuffer.allocateDirect(224 * 224 * 3).order(ByteOrder.nativeOrder())
            val pixels = IntArray(224 * 224)
            resized.getPixels(pixels, 0, 224, 0, 0, 224, 224)
            for (p in pixels) {
                input.put((p shr 16 and 0xFF).toByte())
                input.put((p shr 8 and 0xFF).toByte())
                input.put((p and 0xFF).toByte())
            }
            input.rewind()
            // Quantized uint8 output, scale 1/256.
            val output = Array(1) { ByteArray(1001) }
            interpreter.run(input, output)
            val probs = FloatArray(1001) { (output[0][it].toInt() and 0xFF) / 256f }
            val top = probs.withIndex().sortedByDescending { it.value }.take(3).map { labels[it.index] to it.value }
            return Result(FoodScenes.score(probs, foodIndices), top)
        } finally {
            if (resized !== bitmap) resized.recycle()
        }
    }

    private fun loadModel(context: Context, filename: String): ByteBuffer =
        context.assets.openFd(filename).use { fd ->
            FileInputStream(fd.fileDescriptor).channel.use { ch ->
                ch.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.declaredLength)
            }
        }

    override fun close() {
        interpreter.close()
    }
}

/** Which ImageNet classes count as "food in the picture". Pure Kotlin so it can be unit tested. */
object FoodScenes {

    /** Dishes, fruit and vegetables, plus the plates, bowls and tables food is usually photographed on. */
    val LABELS: Set<String> = setOf(
        // dishes and baked goods
        "guacamole", "consomme", "hot pot", "trifle", "ice cream", "ice lolly", "French loaf", "bagel",
        "pretzel", "cheeseburger", "hotdog", "mashed potato", "carbonara", "chocolate sauce", "dough",
        "meat loaf", "pizza", "potpie", "burrito",
        // fruit and vegetables
        "head cabbage", "broccoli", "cauliflower", "zucchini", "spaghetti squash", "acorn squash",
        "butternut squash", "cucumber", "artichoke", "bell pepper", "cardoon", "mushroom", "Granny Smith",
        "strawberry", "orange", "lemon", "fig", "pineapple", "banana", "jackfruit", "custard apple",
        "pomegranate", "corn",
        // where food is served or cooked ("tray", "mixing bowl" and "confectionery" were seen on real bowl photos)
        "plate", "soup bowl", "mixing bowl", "tray", "wok", "frying pan", "dining table", "restaurant",
        "bakery", "confectionery",
    )

    fun indicesIn(labels: List<String>): IntArray =
        labels.withIndex().filter { it.value in LABELS }.map { it.index }.toIntArray()

    fun score(probabilities: FloatArray, foodIndices: IntArray): Float =
        foodIndices.sumOf { probabilities.getOrElse(it) { 0f }.toDouble() }.toFloat().coerceIn(0f, 1f)
}
