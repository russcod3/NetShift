package edu.cs312.netshift.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import edu.cs312.netshift.AppContainer
import edu.cs312.netshift.model.NetworkSnapshot
import edu.cs312.netshift.model.NetworkTransport
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn

class AppViewModel(private val container: AppContainer) : ViewModel() {
    private val subscription = SharingStarted.WhileSubscribed(stopTimeoutMillis = 5_000)
    private val connectionChanges = ConnectionChangeTracker()
    private val _connectionNotice = MutableStateFlow<NetworkTransport?>(null)
    val connectionNotice = _connectionNotice.asStateFlow()
    var showWelcome by mutableStateOf(true)
        private set
    val network = container.connectivityObserver.observe()
        .onEach { snapshot -> connectionChanges.update(snapshot.transport)?.let { _connectionNotice.value = it } }
        .stateIn(viewModelScope, subscription, NetworkSnapshot())
    val tests = container.testRepository.observeRecent()
        .stateIn(viewModelScope, subscription, emptyList())
    val comparisons = container.testRepository.observeComparisons()
        .stateIn(viewModelScope, subscription, emptyList())
    val handoffs = container.handoffRepository.observeRecent()
        .stateIn(viewModelScope, subscription, emptyList())

    fun observeTest(id: String) = container.testRepository.observeById(id)
    fun renameLocation(oldKey: String, newName: String) { viewModelScope.launch { container.testRepository.renameLocation(oldKey, newName) } }
    fun clearHistory() { viewModelScope.launch { container.testRepository.clear() } }
    fun clearHandoffLog() { viewModelScope.launch { container.handoffRepository.clear() } }
    fun dismissConnectionNotice() { _connectionNotice.value = null }
    fun finishWelcome() { showWelcome = false }
    fun presentWelcome() { showWelcome = true }

    companion object {
        fun factory(container: AppContainer): ViewModelProvider.Factory = viewModelFactory {
            initializer { AppViewModel(container) }
        }
    }
}
