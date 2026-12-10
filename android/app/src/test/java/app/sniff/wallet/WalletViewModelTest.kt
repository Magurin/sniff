package app.sniff.wallet

import androidx.activity.ComponentActivity
import app.sniff.core.model.WalletErrorKind
import app.sniff.core.model.WalletException
import app.sniff.core.model.WalletGateway
import app.sniff.core.model.WalletSession
import app.sniff.trade.session as connectedSession
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The wallet card's buttons always come back. Driven through disconnect(), which runs the same
 * launchAction as connect() and needs no Activity.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class WalletViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setMain() = Dispatchers.setMain(dispatcher)

    @After
    fun resetMain() = Dispatchers.resetMain()

    private class Gateway(connected: WalletSession? = connectedSession()) : WalletGateway {
        override val session = MutableStateFlow(connected)
        var onRestore: suspend () -> WalletSession? = { session.value }
        var onDisconnect: suspend () -> Unit = { session.value = null }
        var disconnects = 0

        override suspend fun restore(): WalletSession? = onRestore()
        override suspend fun connect(host: ComponentActivity): WalletSession = error("needs an Activity")
        override suspend fun signMessage(host: ComponentActivity, message: ByteArray): ByteArray = error("unused")
        override suspend fun signTransaction(host: ComponentActivity, transaction: ByteArray): ByteArray = error("unused")
        override suspend fun disconnect() {
            disconnects++
            onDisconnect()
        }
    }

    @Test
    fun anUnexpectedFailureStillFreesTheButtons() = runTest(dispatcher) {
        val gateway = Gateway()
        val vm = WalletViewModel(gateway, isSeekerDevice = false)
        advanceUntilIdle()
        // Not a WalletException: before the fix this left busy = true for good.
        gateway.onDisconnect = { throw IllegalStateException("Activity result registry is gone") }
        vm.disconnect()
        advanceUntilIdle()
        val state = vm.state.value
        assertFalse(state.busy)
        assertEquals("Couldn't reach the wallet. Try again.", state.error)
        assertEquals(WalletViewModel.GENERIC_ERROR, state.error)
        assertTrue("still connected", state.connected)

        // And the next tap goes through.
        gateway.onDisconnect = { gateway.session.value = null }
        vm.disconnect()
        advanceUntilIdle()
        assertEquals(2, gateway.disconnects)
        assertNull(vm.state.value.error)
        assertFalse(vm.state.value.connected)
    }

    @Test
    fun cancellingInTheWalletIsNotAnError() = runTest(dispatcher) {
        val gateway = Gateway()
        val vm = WalletViewModel(gateway, isSeekerDevice = false)
        gateway.onDisconnect = { throw WalletException(WalletErrorKind.CANCELLED, "Cancelled") }
        vm.disconnect()
        advanceUntilIdle()
        assertNull(vm.state.value.error)
        assertFalse(vm.state.value.busy)
    }

    @Test
    fun aWalletErrorShowsItsOwnMessage() = runTest(dispatcher) {
        val gateway = Gateway()
        val vm = WalletViewModel(gateway, isSeekerDevice = false)
        gateway.onDisconnect = { throw WalletException(WalletErrorKind.FAILED, "The wallet reported an error.") }
        vm.disconnect()
        advanceUntilIdle()
        assertEquals("The wallet reported an error.", vm.state.value.error)
        assertFalse(vm.state.value.busy)
        vm.clearError()
        advanceUntilIdle()
        assertNull(vm.state.value.error)
    }

    @Test
    fun aSecondTapWhileBusyIsIgnored() = runTest(dispatcher) {
        val gateway = Gateway()
        val vm = WalletViewModel(gateway, isSeekerDevice = false)
        advanceUntilIdle()
        val gate = CompletableDeferred<Unit>()
        gateway.onDisconnect = { gate.await() }
        vm.disconnect()
        advanceUntilIdle()
        assertTrue(vm.state.value.busy)
        vm.disconnect()
        advanceUntilIdle()
        assertEquals(1, gateway.disconnects)
        gate.complete(Unit)
        advanceUntilIdle()
        assertFalse(vm.state.value.busy)
    }

    @Test
    fun aBrokenCacheMeansNotConnected() = runTest(dispatcher) {
        val gateway = Gateway(connected = null)
        gateway.onRestore = { throw IllegalStateException("corrupt session cache") }
        val vm = WalletViewModel(gateway, isSeekerDevice = true)
        assertTrue("neither Connect nor an address yet", vm.state.value.restoring)
        advanceUntilIdle()
        val state = vm.state.value
        assertFalse(state.restoring)
        assertFalse(state.connected)
        assertNull(state.error)
        assertTrue(state.isSeekerDevice)
    }
}
