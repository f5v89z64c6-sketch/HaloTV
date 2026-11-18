package com.ambilight.tv

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Toast

/**
 * Cible du raccourci « Arrêter la capture » (appui long sur l'icône, si le lanceur
 * affiche les raccourcis d'app). Invisible : arrête proprement la capture — ce qui
 * remet l'ampoule dans son état d'origine — puis se ferme aussitôt.
 */
class StopCaptureActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (ScreenCaptureService.isRunning) {
            stopService(Intent(this, ScreenCaptureService::class.java))
            Toast.makeText(this, "Ambilight arrêté, ampoule restaurée", Toast.LENGTH_SHORT).show()
        } else {
            ShellyController.restorePendingLightState(this)
            Toast.makeText(this, "Aucune capture en cours", Toast.LENGTH_SHORT).show()
        }
        finish()
    }
}
