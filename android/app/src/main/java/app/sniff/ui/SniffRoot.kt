package app.sniff.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.sniff.AppContainer
import app.sniff.core.model.WalletException
import app.sniff.wallet.MemoTestTransaction
import com.funkatronics.encoders.Base58
import com.solanamobile.seekerconnect.compose.SeekerConnectButton
import com.solanamobile.seekerconnect.compose.SeekerConnectDialogs
import kotlinx.coroutines.launch

/**
 * UI root. Wave 0: the G0 wallet check (connect + sign a message). Owner from wave 1: stream U,
 * which replaces this with navigation; keep `SeekerConnectDialogs` rendered once at the root.
 */
@Composable
fun SniffRoot(container: AppContainer, host: ComponentActivity) {
    val wallet = container.seekerWallet
    val session by wallet.session.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    fun run(action: suspend () -> String?) {
        scope.launch {
            busy = true
            message = null
            message = try {
                action()
            } catch (e: WalletException) {
                "Failed: ${e.kind} ${e.message}"
            } finally {
                busy = false
            }
        }
    }

    Scaffold(modifier = Modifier.fillMaxSize()) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("Sniff", style = MaterialTheme.typography.titleLarge)
            val current = session
            if (current == null) {
                SeekerConnectButton(onClick = { run { wallet.connect(host); null } }, enabled = !busy)
            } else {
                Text(
                    "Connected: ${current.address}",
                    modifier = Modifier.testTag("address"),
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.Center,
                )
                Text("signTransactions: ${current.supportsSignTransactions}", style = MaterialTheme.typography.bodySmall)
                Button(
                    onClick = {
                        run {
                            val signature = wallet.signMessage(host, "Sniff wallet check".encodeToByteArray())
                            "Signature (${signature.size} bytes): ${Base58.encodeToString(signature)}"
                        }
                    },
                    enabled = !busy,
                ) { Text("Sign message") }
                Button(
                    onClick = {
                        run {
                            val tx = MemoTestTransaction.build(current.publicKey, "Sniff sign test")
                            val signed = wallet.signTransaction(host, tx)
                            val sig = signed.copyOfRange(1, 65)
                            "Signed tx (${signed.size} bytes, message unchanged: " +
                                "${MemoTestTransaction.messageOf(signed).contentEquals(MemoTestTransaction.messageOf(tx))}): " +
                                Base58.encodeToString(sig)
                        }
                    },
                    enabled = !busy,
                ) { Text("Sign test transaction") }
                OutlinedButton(
                    onClick = {
                        run {
                            // Dummy blockhash and an unfunded key: the RPC must reject it; this only shows
                            // whether the wallet broadcasts.
                            val tx = MemoTestTransaction.build(current.publicKey, "Sniff send test")
                            val sig = wallet.signAndSendTransaction(host, tx)
                            "Sent: ${Base58.encodeToString(sig)}"
                        }
                    },
                    enabled = !busy,
                ) { Text("Sign and send test transaction") }
                OutlinedButton(onClick = { run { wallet.disconnect(); null } }, enabled = !busy) {
                    Text("Disconnect")
                }
            }
            message?.let {
                Text(it, modifier = Modifier.testTag("result"), style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
            }
        }
    }
    SeekerConnectDialogs(wallet.dialogs)
}
