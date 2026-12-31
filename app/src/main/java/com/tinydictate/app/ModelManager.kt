package com.tinydictate.app

import android.content.Context
import java.io.File
import java.io.FileOutputStream

object ModelManager {
    private const val MODELS_DIR = "models"
    private const val ASSET_MODELS_DIR = "models"
    private const val VERSION_FILE = ".models_version"

    // Bump this whenever pinned TinyASR commit or model packs change
    const val MODEL_VERSION = "tinyasr-c2e03f26442a-v1"

    const val EN_PACK = "en-ru-uk.tzf"
    const val HI_PACK = "hi-mr-ur.tzf"
    const val VAD = "silero_vad.onnx"

    private val modelFiles = listOf(EN_PACK, HI_PACK, VAD)
    private val extractLock = Any()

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
        val versionFile = File(dir, VERSION_FILE)
        if (!versionFile.exists()) return false
        val installedVersion = runCatching { versionFile.readText().trim() }.getOrNull()
        if (installedVersion != MODEL_VERSION) return false

        return modelFiles.all { name ->
            val f = File(dir, name)
            f.exists() && f.length() > 0L
        }
    }

    /**
     * Copies uncompressed .tzf / .onnx model files from APK assets into filesDir/models.
     * Synchronized and version-stamped so concurrent calls or partial writes never corrupt state.
     * (Assets are gunzipped during CI so aapt2 never strips .gz extensions.)
     */
    fun ensureModelsExtracted(
        context: Context,
        onProgress: ((String) -> Unit)? = null
    ) {
        synchronized(extractLock) {
            if (areModelsReady(context)) {
                return
            }

            val dir = modelsDir(context)
            val assets = context.assets
            val versionFile = File(dir, VERSION_FILE)
            if (versionFile.exists()) {
                versionFile.delete()
            }

            for (name in modelFiles) {
                onProgress?.invoke("Preparing $name...")
                val outFile = File(dir, name)
                val tmpFile = File(dir, "$name.tmp")
                if (tmpFile.exists()) tmpFile.delete()

                var copiedBytes = 0L
                assets.open("$ASSET_MODELS_DIR/$name").use { input ->
                    FileOutputStream(tmpFile).use { out ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            out.write(buffer, 0, read)
                            copiedBytes += read
                        }
                        out.fd.sync()
                    }
                }

                if (copiedBytes <= 0L) {
                    tmpFile.delete()
                    throw RuntimeException("Bundled asset $name is empty")
                }

                // Verify expected size matches uncompressed asset fd if available
                runCatching {
                    assets.openFd("$ASSET_MODELS_DIR/$name").use { afd ->
                        if (afd.length > 0L && copiedBytes != afd.length) {
                            tmpFile.delete()
                            throw RuntimeException("Incomplete copy for $name ($copiedBytes / ${afd.length})")
                        }
                    }
                }

                if (outFile.exists()) {
                    outFile.delete()
                }
                if (!tmpFile.renameTo(outFile)) {
                    tmpFile.copyTo(outFile, overwrite = true)
                    tmpFile.delete()
                }
            }

            // Stamp version ONLY after every file has been extracted and verified
            val tmpVersion = File(dir, "$VERSION_FILE.tmp")
            tmpVersion.writeText(MODEL_VERSION)
            if (!tmpVersion.renameTo(versionFile)) {
                tmpVersion.copyTo(versionFile, overwrite = true)
                tmpVersion.delete()
            }

            onProgress?.invoke("Offline models ready")
        }
    }
}
