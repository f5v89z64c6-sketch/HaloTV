package com.ambilight.tv

import android.content.Context
import android.content.pm.PackageManager
import android.util.Log

/**
 * Détecte si une vidéo 4K ou protégée (DRM) est en lecture, sans gêner l'affichage.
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
/** Vidéo en lecture : largeur de l'image (0 si inconnue) et protection DRM. */
internal data class VideoInfo(val width: Int, val protected: Boolean)

internal class VideoFormatDetector {
    private var knownDecoderIds: Set<String> = emptySet()
    private var cachedWidth = 0

    /**
     * Vidéo en lecture, ou VideoInfo(0, false) s'il n'y en a pas ; null si illisible.
     * Une vidéo protégée (Netflix, Prime Video, Molotov…) passe par un décodeur
     * « sécurisé » : sa taille n'est pas lisible (et inutile), seul le drapeau compte.
     */
    fun currentVideo(): VideoInfo? {
        val decoders = activeVideoDecoders() ?: return null
        if (decoders.isEmpty()) {
            knownDecoderIds = emptySet()
            cachedWidth = 0
            return VideoInfo(0, false)
        }
        if (decoders.values.any { it }) return VideoInfo(0, true)
        if (decoders.keys != knownDecoderIds) {
            // Nouveau décodeur : laisser à la vidéo le temps d'afficher sa première image.
            val width = largestVideoLayerWidth() ?: return null
            if (width == 0) return VideoInfo(0, false) // pas encore d'image : on réessaiera
            knownDecoderIds = decoders.keys
            cachedWidth = width
            Log.i(TAG, "Nouvelle vidéo : largeur $width (décodeurs ${decoders.keys})")
        }
        return VideoInfo(cachedWidth, false)
    }

    /** Décodeurs vidéo actifs : identifiant → décodeur sécurisé (DRM) ; null si illisible. */
    private fun activeVideoDecoders(): Map<String, Boolean>? {
        val output = run("dumpsys", "media.resource_manager") ?: return null
        val decoders = mutableMapOf<String, Boolean>()
        var currentId: String? = null
        var currentIsVideo = false
        for (line in output) {
            val trimmed = line.trim()
            if (trimmed.startsWith("Events logs")) break
            when {
                trimmed.startsWith("Id:") -> {
                    currentId = trimmed.removePrefix("Id:").trim()
                    currentIsVideo = false
                }
                trimmed.startsWith("Name:") -> {
                    val name = trimmed.lowercase()
                    currentIsVideo = name.contains("video.decoder") ||
                        (name.contains(".video.") && !name.contains("encoder"))
                    val id = currentId
                    if (currentIsVideo && id != null) {
                        decoders[id] = name.contains(".secure")
                    }
                }
                // Ressource « secure-codec/... » (mais pas « non-secure-codec ») : DRM.
                currentIsVideo && trimmed.startsWith("secure-codec") -> {
                    currentId?.let { decoders[it] = true }
                }
            }
        }
        return decoders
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
