package fr.famille.lermine.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import fr.famille.lermine.data.PinStore
import kotlinx.coroutines.delay

private const val PIN_LENGTH = 4

/** First launch or "Changer le code": the code is typed twice. */
@Composable
fun PinSetupScreen(pins: PinStore, firstLaunch: Boolean, onDone: () -> Unit, onCancel: (() -> Unit)?) {
    var first by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val title = if (first == null) "Choisis un code parent" else "Tape le code une 2e fois"
    val subtitle = if (first == null) {
        if (firstLaunch) "Bienvenue ! Ce code à 4 chiffres protège le mode parent. Ne le donne pas à ton enfant."
        else "Nouveau code à 4 chiffres"
    } else "Pour vérifier"
    PinPad(title, subtitle, error, onCancel) { pin ->
        val firstPin = first
        if (firstPin == null) {
            first = pin
            error = null
        } else if (firstPin == pin) {
            pins.setPin(pin)
            onDone()
        } else {
            first = null
            error = "Les deux codes sont différents. Recommence."
        }
    }
}

@Composable
fun PinEntryScreen(pins: PinStore, onSuccess: () -> Unit, onCancel: () -> Unit) {
    var error by remember { mutableStateOf<String?>(null) }
    var lockMs by remember { mutableStateOf(pins.lockRemainingMs()) }
    LaunchedEffect(lockMs > 0) {
        while (lockMs > 0) {
            delay(500)
            lockMs = pins.lockRemainingMs()
        }
    }
    val lockedText = if (lockMs > 0) "Trop d'essais. Attends ${(lockMs + 999) / 1000} s." else error
    PinPad("Code parent", "Tape ton code à 4 chiffres", lockedText, onCancel, enabled = lockMs == 0L) { pin ->
        if (pins.check(pin)) {
            onSuccess()
        } else {
            error = "Code incorrect"
            lockMs = pins.lockRemainingMs()
        }
    }
}

@Composable
private fun PinPad(
    title: String,
    subtitle: String,
    error: String?,
    onCancel: (() -> Unit)?,
    enabled: Boolean = true,
    onComplete: (String) -> Unit,
) {
    var typed by remember(title) { mutableStateOf("") }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(title, fontSize = 26.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Text(subtitle, fontSize = 16.sp, textAlign = TextAlign.Center)
        Spacer(Modifier.height(20.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            repeat(PIN_LENGTH) { i ->
                Box(
                    Modifier.size(20.dp).background(
                        if (i < typed.length) MaterialTheme.colorScheme.primary else Color(0xFFE5D9C8),
                        CircleShape,
                    )
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        Text(error ?: "", color = Color(0xFFB3261E), fontSize = 16.sp, modifier = Modifier.height(24.dp))
        Spacer(Modifier.height(8.dp))
        val rows = listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf("", "0", "<"))
        for (row in rows) {
            Row(horizontalArrangement = Arrangement.spacedBy(18.dp), modifier = Modifier.padding(vertical = 7.dp)) {
                for (key in row) {
                    when (key) {
                        "" -> Box(Modifier.size(76.dp), contentAlignment = Alignment.Center) {
                            if (onCancel != null) TextButton(onClick = onCancel) { Text("Annuler") }
                        }
                        "<" -> FilledTonalButton(
                            onClick = { typed = typed.dropLast(1) },
                            modifier = Modifier.size(76.dp),
                            shape = CircleShape,
                            contentPadding = PaddingValues(0.dp),
                        ) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Effacer") }
                        else -> FilledTonalButton(
                            onClick = {
                                if (!enabled || typed.length >= PIN_LENGTH) return@FilledTonalButton
                                typed += key
                                if (typed.length == PIN_LENGTH) {
                                    val pin = typed
                                    typed = ""
                                    onComplete(pin)
                                }
                            },
                            modifier = Modifier.size(76.dp),
                            shape = CircleShape,
                            contentPadding = PaddingValues(0.dp),
                        ) { Text(key, fontSize = 28.sp) }
                    }
                }
            }
        }
    }
}
