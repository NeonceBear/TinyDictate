package com.tinydictate.app

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.util.zip.GZIPInputStream

object ModelManager {
    private const val MODELS_DIR = "models"
    private const val ASSET_MODELS_DIR = "models"

    const val EN_PACK_GZ = "en-ru-uk.tzf.gz"
    const val EN_PACK = "en-ru-uk.tzf"

    const val HI_PACK_GZ = "hi-mr-ur.tzf.gz"
    const val HI_PACK = "hi-mr-ur.tzf"

    const val VAD_GZ = "silero_vad.onnx.gz"
    const val VAD = "silero_vad.onnx"

    private val entries = listOf(
        EN_PACK_GZ to EN_PACK,
        HI_PACK_GZ to HI_PACK,
        VAD_GZ to VAD,
    )

    fun modelsDir(context: Context): File {
        val dir = File(context.filesDir, MODELS_DIR)
        if (!dir.exists()) {
            dir.mkdirs()
        }
        return dir
    }

    fun asrPathFor(context: Context, lang: String): File {
        val name = if (lang == DictationPrefs.LANG_HI) HI_PACK else EN_PACK
        return File(modelsDir(context), name)
    }

    fun vadPath(context: Context): File {
        return File(modelsDir(context), VAD)
    }

    fun areModelsReady(context: Context): Boolean {
        val dir = modelsDir(context)
        return entries.all { (_, targetName) ->
            val f = File(dir, targetName)
            f.exists() && f.length() > 1024L
        }
    }

    /**
     * Decompresses bundled .gz model packs from APK assets into filesDir/models once.
     * Safe to call from a background thread.
     */
    fun ensureModelsExtracted(
        context: Context,
        onProgress: ((String) -> Unit)? = null
    ) {
        val dir = modelsDir(context)
        val assets = context.assets

        for ((assetName, targetName) in entries) {
            val outFile = File(dir, targetName)
            if (outFile.exists() && outFile.length() > 1024L) {
                continue
            }

            onProgress?.invoke("Preparing $targetName...")
            val tmpFile = File(dir, "$targetName.tmp")
            if (tmpFile.exists()) {
                tmpFile.delete()
            }

            assets.open("$ASSET_MODELS_DIR/$assetName").use { raw ->
                GZIPInputStream(raw).use { gzip ->
                    FileOutputStream(tmpFile).use { out ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val read = gzip.read(buffer)
                            if (read <= 0) break
                            out.write(buffer, 0, read)
                        }
                        out.flush()
                    }
                }
            }

            if (!tmpFile.renameTo(outFile)) {
                tmpFile.copyTo(outFile, overwrite = true)
                tmpFile.delete()
            }
        }

        onProgress?.invoke("Offline models ready")
    }
}
