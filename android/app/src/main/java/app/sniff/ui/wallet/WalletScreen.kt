package app.sniff.ui.wallet

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** My wallet screen. Placeholder from the lead; owner: stream WATCH. */
@Composable
fun WalletScreen(onBack: () -> Unit, onOpenToken: (String) -> Unit) {
    Column(Modifier.fillMaxSize().padding(24.dp)) {
        TextButton(onClick = onBack) { Text("Back") }
        Text("My wallet", style = MaterialTheme.typography.headlineMedium)
    }
}
