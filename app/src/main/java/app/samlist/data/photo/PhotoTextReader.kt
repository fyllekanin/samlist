package app.samlist.data.photo

import android.content.Context
import android.net.Uri
import app.samlist.data.markdown.AddManyParser
import app.samlist.data.markdown.PhotoLine
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlin.math.atan2

/** Reads the text in a picture, on the device: the picture is never sent anywhere, and it works offline. */
object PhotoTextReader {

    /** One line of text per line, empty if there is none. Throws when the file isn't a picture it can open. */
    suspend fun read(context: Context, picture: Uri): String {
        val image = withContext(Dispatchers.IO) { InputImage.fromFilePath(context, picture) }
        return TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS).use { recognizer ->
            val found = recognizer.process(image).await().textBlocks.flatMap { it.lines }
            val lines = found.mapNotNull { line ->
                val box = line.boundingBox ?: return@mapNotNull null
                PhotoLine(line.text, box.left, box.top, box.right, box.bottom)
            }
            // From the longest line's lower edge; the reader's own angle is 0 for pictures that are only a little crooked
            val edge = found.maxByOrNull { it.boundingBox?.width() ?: 0 }?.cornerPoints
            val tilt = if (edge == null || edge.size < 4) 0.0 else
                Math.toDegrees(atan2((edge[2].y - edge[3].y).toDouble(), (edge[2].x - edge[3].x).toDouble()))
            AddManyParser.photoToText(lines, tilt)
        }
    }
}
