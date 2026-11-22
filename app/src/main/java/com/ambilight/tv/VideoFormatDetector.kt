package com.ambilight.tv

import android.content.Context
import android.content.pm.PackageManager
import android.util.Log

/**
 * Détecte si une vidéo 4K est en lecture, sans gêner l'affichage.
 *
 * - Toutes les quelques secondes, on lit la liste des décodeurs actifs
 *   (`dumpsys media.resource_manager`) : c'est le serveur média qui répond, le
 *   compositeur d'affichage n'est pas sollicité.
 * - Seulement quand un **nouveau** décodeur vidéo apparaît (début d'un film), on lit
 *   une fois l'état du compositeur (`dumpsys SurfaceFlinger`) pour connaître la taille
 *   de l'image vidéo. Cette lecture bloque l'affichage ~90 ms sur la TCL : la répéter
 *   toutes les 3 s faisait elle-même sauter des images.
 *
 * Nécessite la permission android.permission.DUMP, accordée une fois par adb :
 *     adb shell pm grant com.ambilight.tv android.permission.DUMP
 */
internal class VideoFormatDetector {
    private var knownDecoderIds: Set<String> = emptySet()
    private var cachedWidth = 0

    /** Largeur de la vidéo en lecture (0 = aucune vidéo), null si illisible. */
    fun currentVideoWidth(): Int? {
        val decoders = activeVideoDecoderIds() ?: return null
        if (decoders.isEmpty()) {
            knownDecoderIds = emptySet()
            cachedWidth = 0
            return 0
        }
        if (decoders != knownDecoderIds) {
            // Nouveau décodeur : laisser à la vidéo le temps d'afficher sa première image.
            val width = largestVideoLayerWidth() ?: return null
            if (width == 0) return 0 // pas encore d'image : on réessaiera au prochain tour
            knownDecoderIds = decoders
            cachedWidth = width
            Log.i(TAG, "Nouvelle vidéo : largeur $width (décodeurs $decoders)")
        }
        return cachedWidth
    }

    /** Identifiants des clients décodeurs vidéo actifs, null si illisible. */
    private fun activeVideoDecoderIds(): Set<String>? {
        val output = run("dumpsys", "media.resource_manager") ?: return null
        val ids = mutableSetOf<String>()
        var currentId: String? = null
        for (line in output) {
            val trimmed = line.trim()
            if (trimmed.startsWith("Events logs")) break
            if (trimmed.startsWith("Id:")) {
                currentId = trimmed.removePrefix("Id:").trim()
                continue
            }
            if (!trimmed.startsWith("Name:")) continue
            val name = trimmed.lowercase()
            val isVideoDecoder = name.contains("video.decoder") ||
                (name.contains(".video.") && !name.contains("encoder"))
            if (isVideoDecoder) currentId?.let { ids += it }
        }
        return ids
    }

    /** Largeur du plus grand tampon des calques vidéo (« SurfaceView »), null si illisible. */
    private fun largestVideoLayerWidth(): Int? {
        val output = run("dumpsys", "SurfaceFlinger") ?: return null
        var currentLayerIsVideo = false
        var largest = 0
        for (line in output) {
            val header = LAYER_HEADER.find(line)
            if (header != null) {
                currentLayerIsVideo = header.groupValues[1].startsWith("SurfaceView")
                continue
            }
            if (!currentLayerIsVideo) continue
            val width = ACTIVE_BUFFER.find(line)?.groupValues?.get(1)?.toIntOrNull() ?: continue
            if (width > largest) largest = width
        }
        return largest
    }

    private fun run(vararg command: String): List<String>? = try {
        val process = ProcessBuilder(*command).redirectErrorStream(true).start()
        val lines = process.inputStream.bufferedReader().readLines()
        process.waitFor()
        lines
    } catch (error: Exception) {
        Log.w(TAG, "Commande ${command.joinToString(" ")} impossible", error)
        null
    }

    companion object {
        private const val TAG = "AmbilightVideo"
        private val LAYER_HEADER = Regex("""^\+ Layer 0x[0-9a-f]+ \((.*)\)""")
        private val ACTIVE_BUFFER = Regex("""activeBuffer=\[(\d+)x(\d+)""")

        fun hasPermission(context: Context): Boolean =
            context.checkSelfPermission(android.Manifest.permission.DUMP) ==
                PackageManager.PERMISSION_GRANTED
    }
}
