package com.carlog.presentation.screens.settings

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.carlog.R
import com.carlog.data.repository.CarRepository
import com.carlog.di.DefaultDispatcher
import com.carlog.integration.LadogaAccess
import com.carlog.integration.LadogaGrant
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

/** Машина, к которой «Ладога» получила доступ. */
data class LadogaConnection(val carId: Long, val createdAt: Long, val title: String)

data class LadogaAccessState(
    /** Раздел показываем, если «Ладога» установлена или доступ когда-то выдавался */
    val visible: Boolean = false,
    val connections: List<LadogaConnection> = emptyList()
)

@HiltViewModel
class LadogaAccessViewModel @Inject constructor(
    carRepository: CarRepository,
    private val access: LadogaAccess,
    @DefaultDispatcher private val dispatcher: CoroutineDispatcher
) : ViewModel() {

    private val installed = access.isLadogaInstalled()

    val state: StateFlow<LadogaAccessState> =
        combine(access.grantsFlow, carRepository.getAllCars()) { grants, cars ->
            val byId = cars.associateBy { it.id }
            LadogaAccessState(
                visible = installed || grants.isNotEmpty(),
                connections = grants.mapNotNull { grant ->
                    val car = byId[grant.carId]?.takeIf { it.createdAt == grant.createdAt }
                        ?: return@mapNotNull null
                    val plate = car.licensePlate?.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
                    LadogaConnection(grant.carId, grant.createdAt, "${car.brand} ${car.model}$plate")
                }.sortedBy { it.title }
            )
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LadogaAccessState())

    init {
        // Доступы к удалённым машинам снимаем сразу: в списке их всё равно не показать
        viewModelScope.launch {
            carRepository.getAllCars().collect { cars ->
                withContext(dispatcher) { access.revokeStale(cars.associate { it.id to it.createdAt }) }
            }
        }
    }

    fun revoke(connection: LadogaConnection, onDone: () -> Unit) {
        viewModelScope.launch {
            withContext(dispatcher) { access.revoke(LadogaGrant(connection.carId, connection.createdAt)) }
            onDone()
        }
    }

    fun revokeAll(onDone: () -> Unit) {
        viewModelScope.launch {
            withContext(dispatcher) { access.revokeAll() }
            onDone()
        }
    }
}

/** Раздел настроек: какие машины читает «Ладога», и отзыв доступа. */
@Composable
fun LadogaAccessSection(viewModel: LadogaAccessViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsState()
    if (!state.visible) return
    val context = LocalContext.current
    val revoked = stringResource(R.string.settings_ladoga_revoked)
    val toast = { Toast.makeText(context, revoked, Toast.LENGTH_SHORT).show() }

    HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
    SettingsSection(title = stringResource(R.string.settings_ladoga_section))
    Text(
        text = stringResource(R.string.settings_ladoga_subtitle),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp)
    )
    if (state.connections.isEmpty()) {
        ListItem(headlineContent = { Text(stringResource(R.string.settings_ladoga_none)) })
    }
    for (connection in state.connections) {
        ListItem(
            headlineContent = { Text(connection.title) },
            trailingContent = {
                TextButton(onClick = { viewModel.revoke(connection, toast) }) {
                    Text(stringResource(R.string.settings_ladoga_revoke))
                }
            }
        )
    }
    ListItem(
        headlineContent = { Text(stringResource(R.string.settings_ladoga_revoke_all)) },
        supportingContent = { Text(stringResource(R.string.settings_ladoga_revoke_all_subtitle)) },
        modifier = Modifier.clickable { viewModel.revokeAll(toast) }
    )
}
