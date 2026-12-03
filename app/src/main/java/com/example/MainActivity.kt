package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.example.data.local.FouadAgentDatabase
import com.example.data.repository.FouadRepository
import com.example.ui.screens.ChatDrawerContent
import com.example.ui.screens.ChatHomeScreen
import com.example.ui.screens.LocalServerScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.FouadAgentTheme
import com.example.ui.viewmodel.MainViewModel
import kotlinx.coroutines.launch

const val ROUTE_CHAT = "chat"
const val ROUTE_SETTINGS = "settings"
const val ROUTE_LOCAL_SERVER = "local_server"

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            FouadAgentTheme {
                FouadAgentApp()
            }
        }
    }
}

@Composable
fun FouadAgentApp() {
    val context = LocalContext.current.applicationContext
    val repository = remember(context) {
        val db = FouadAgentDatabase.getInstance(context)
        FouadRepository(db)
    }
    val viewModel: MainViewModel = viewModel(factory = MainViewModel.Factory(repository))
    val chatState by viewModel.chatState.collectAsStateWithLifecycle()
    val serverState by viewModel.serverState.collectAsStateWithLifecycle()

    val navController = rememberNavController()
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val scope = rememberCoroutineScope()

    NavHost(
        navController = navController,
        startDestination = ROUTE_CHAT
    ) {
        composable(ROUTE_CHAT) {
            ModalNavigationDrawer(
                drawerState = drawerState,
                drawerContent = {
                    ChatDrawerContent(
                        conversations = chatState.conversations,
                        activeConversationId = chatState.activeConversation?.id,
                        searchQuery = chatState.searchQuery,
                        localServerEnabled = chatState.settings.localServerEnabled,
                        onSearchQueryChange = viewModel::updateSearchQuery,
                        onNewChat = {
                            viewModel.startNewChat()
                            scope.launch { drawerState.close() }
                        },
                        onSelectConversation = { convId ->
                            viewModel.selectConversation(convId)
                            scope.launch { drawerState.close() }
                        },
                        onTogglePin = viewModel::togglePinConversation,
                        onRenameConversation = viewModel::renameConversation,
                        onDeleteConversation = viewModel::deleteConversation,
                        onOpenSettings = {
                            scope.launch { drawerState.close() }
                            navController.navigate(ROUTE_SETTINGS)
                        },
                        onOpenServerHub = {
                            scope.launch { drawerState.close() }
                            navController.navigate(ROUTE_LOCAL_SERVER)
                        }
                    )
                }
            ) {
                ChatHomeScreen(
                    uiState = chatState,
                    onOpenDrawer = { scope.launch { drawerState.open() } },
                    onOpenSettings = { navController.navigate(ROUTE_SETTINGS) },
                    onOpenServerHub = { navController.navigate(ROUTE_LOCAL_SERVER) },
                    onComposerChange = viewModel::updateComposerText,
                    onSendMessage = viewModel::sendMessage,
                    onCancelGeneration = viewModel::cancelGeneration,
                    onSelectModel = viewModel::selectModel,
                    onTogglePinModel = viewModel::toggleModelPinned,
                    onToggleLocalServerMode = viewModel::toggleLocalServerMode,
                    onRefreshModels = viewModel::refreshDynamicModels,
                    onClearSnackbar = viewModel::clearSnackbar
                )
            }
        }

        composable(ROUTE_SETTINGS) {
            SettingsScreen(
                uiState = chatState,
                getEffectiveKey = viewModel::getEffectiveApiKey,
                onBack = { navController.popBackStack() },
                onSaveProviderKey = viewModel::saveProviderKey,
                onTestAllKeys = viewModel::testAllProviders,
                onRefreshModels = viewModel::refreshDynamicModels,
                onSaveAppSettings = viewModel::saveAppSettings,
                onClearSnackbar = viewModel::clearSnackbar
            )
        }

        composable(ROUTE_LOCAL_SERVER) {
            LocalServerScreen(
                serverUrl = chatState.settings.localServerUrl,
                serverState = serverState,
                snackbarMessage = chatState.snackbarMessage,
                onBack = { navController.popBackStack() },
                onRefreshStatus = viewModel::refreshServerStatus,
                onToggleSse = {
                    if (serverState.isSseStreaming) {
                        viewModel.stopSseStream()
                    } else {
                        viewModel.startSseStream()
                    }
                },
                onSetResetContext = viewModel::setResetServerContext,
                onExecuteCommand = viewModel::executeServerCommand,
                onDirInputChange = viewModel::updateCurrentDirInput,
                onLoadDirectory = viewModel::loadServerDirectory,
                onReadFile = viewModel::readServerFile,
                onInjectFileToChat = {
                    viewModel.injectOpenedFileToChat()
                    navController.popBackStack()
                },
                onClearSnackbar = viewModel::clearSnackbar
            )
        }
    }
}
