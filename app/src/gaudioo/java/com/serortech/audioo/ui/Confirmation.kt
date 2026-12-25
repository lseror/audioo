package com.serortech.audioo.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

val ROUGE_ACTION = Color(0xFFD32F2F)

/**
 * Confirmation d'une action destructrice (user-interface.md) : case à cocher nommant
 * l'action à la première personne ; bouton Valider blanc et inerte sans la case, rouge avec.
 * Composant unique de l'appli : aucune copie par écran.
 */
@Composable
fun ConfirmationDestructive(
    titre: String,
    caseTexte: String,
    onValider: () -> Unit,
    onAnnuler: () -> Unit,
    details: @Composable () -> Unit = {},
) {
    var coche by remember(caseTexte) { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onAnnuler,
        title = { Text(titre) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                details()
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().toggleable(value = coche, role = Role.Checkbox, onValueChange = { coche = it }),
                ) {
                    Checkbox(checked = coche, onCheckedChange = null)
                    Text(caseTexte)
                }
            }
        },
        confirmButton = {
            Button(
                enabled = coche,
                colors = ButtonDefaults.buttonColors(containerColor = ROUGE_ACTION, contentColor = Color.White,
                    disabledContainerColor = Color.White, disabledContentColor = ROUGE_ACTION),
                onClick = onValider,
            ) { Text("Valider") }
        },
        dismissButton = { TextButton(onClick = onAnnuler) { Text("Annuler") } },
    )
}
