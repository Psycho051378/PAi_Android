package com.pai.android.ui.navigation

import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.navigation.NavHostController
import com.google.accompanist.navigation.animation.AnimatedNavHost
import com.google.accompanist.navigation.animation.rememberAnimatedNavController
import com.google.accompanist.navigation.animation.composable
import com.pai.android.ui.screens.AboutScreen
import com.pai.android.ui.screens.AppHelpScreen
import com.pai.android.ui.screens.AuditLogScreen
import com.pai.android.ui.screens.LogTerminalScreen
import com.pai.android.ui.screens.AgentTaskHistoryScreen
import com.pai.android.ui.screens.AppearanceSettingsScreen
import com.pai.android.ui.screens.ApprovalSettingsScreen
import com.pai.android.ui.screens.AgentPermissionsScreen
import com.pai.android.ui.screens.AgentEvalScreen
import com.pai.android.ui.screens.RightsSettingsScreen
import com.pai.android.ui.screens.EventsScreen
import com.pai.android.ui.screens.FileBrowserScreen
import com.pai.android.ui.screens.CameraScreen
import com.pai.android.ui.screens.ChatDetailScreen
import com.pai.android.ui.screens.ChatListScreen
import com.pai.android.ui.screens.HomeDashboardScreen
import com.pai.android.ui.screens.MemoryManagementScreen
import com.pai.android.ui.screens.PermissionsScreen
import com.pai.android.ui.screens.ProjectListScreen
import com.pai.android.ui.screens.SchedulerTasksScreen
import com.pai.android.ui.screens.SkillStoreScreen
import com.pai.android.ui.screens.ProviderSettingsScreen
import com.pai.android.ui.screens.RoleListScreen
import com.pai.android.ui.screens.SettingsScreen
import com.pai.android.ui.screens.VoiceSettingsScreen
import com.pai.android.ui.screens.ManufacturerSettingsScreen
import com.pai.android.ui.screens.McpServersScreen
import com.pai.android.ui.screens.MqttSettingsScreen
import com.pai.android.ui.screens.RouterSettingsScreen
import com.pai.android.ui.screens.WebSearchSettingsScreen
import com.pai.android.ui.screens.ProactiveSettingsScreen
import com.pai.android.ui.screens.RagDocumentsScreen
import com.pai.android.ui.screens.ResearchScreen
import com.pai.android.ui.screens.SmartRouterSettingsScreen
import com.pai.android.ui.screens.TelegramSettingsScreen
import androidx.navigation.NavGraphBuilder
import com.google.accompanist.navigation.animation.navigation

/**
 * Конфигурации анимаций для различных экранов.
 */
object NavigationAnimations {
    // Fade анимация (для настроек, вспомогательных экранов)
    val fadeInAnim = fadeIn(animationSpec = tween(200))
    val fadeOutAnim = fadeOut(animationSpec = tween(200))
    
    // Slide горизонтально (для основного перехода)
    val slideInHorizontalAnim = slideInHorizontally(
        initialOffsetX = { fullWidth -> fullWidth },
        animationSpec = tween(300)
    )
    val slideOutHorizontalAnim = slideOutHorizontally(
        targetOffsetX = { fullWidth -> -fullWidth },
        animationSpec = tween(300)
    )
    
    // Slide вертикально (для камеры, модальных окон)
    val slideInVerticalAnim = slideInVertically(
        initialOffsetY = { fullHeight -> fullHeight },
        animationSpec = tween(350)
    )
    val slideOutVerticalAnim = slideOutVertically(
        targetOffsetY = { fullHeight -> -fullHeight },
        animationSpec = tween(350)
    )
    
    // Slide горизонтально (обратное направление - для возврата назад)
    val slideInHorizontalReverseAnim = slideInHorizontally(
        initialOffsetX = { fullWidth -> -fullWidth },
        animationSpec = tween(300)
    )
    val slideOutHorizontalReverseAnim = slideOutHorizontally(
        targetOffsetX = { fullWidth -> fullWidth },
        animationSpec = tween(300)
    )
}

/**
 * Маршруты приложения.
 */
sealed class Screen(val route: String) {
    object ChatList : Screen("chat_list")
    object ChatDetail : Screen("chat_detail/{chatId}") {
        fun createRoute(chatId: String) = "chat_detail/$chatId"
    }
    object Settings : Screen("settings")
    object ProviderSettings : Screen("provider_settings")
    object RoleList : Screen("role_list")
    object Camera : Screen("camera")
    object WebSearchSettings : Screen("web_search_settings")
    object AppearanceSettings : Screen("appearance_settings")
    object ProactiveSettings : Screen("proactive_settings")
    object About : Screen("about")
    object Help : Screen("app_help")
    object LogTerminal : Screen("log_terminal")
    object MemoryManagement : Screen("memory_management")
    object Projects : Screen("projects")
    object SchedulerTasks : Screen("scheduler_tasks")
    object AgentTasks : Screen("agent_tasks")
    object SkillStore : Screen("skill_store")
    object VoiceSettings : Screen("voice_settings")
    object RouterSettings : Screen("router_settings")
    object HomeDashboard : Screen("home_dashboard")
    object SmartRouterSettings : Screen("smart_router_settings")
    object ManufacturerSettings : Screen("manufacturer_settings")
    object Permissions : Screen("permissions")
    object PermissionsSettings : Screen("permissions_settings")
    object ApprovalSettings : Screen("approval_settings")
    object AgentPermissions : Screen("agent_permissions")
    object AgentEval : Screen("agent_eval")
    object RightsSettings : Screen("rights_settings")
    object AuditLog : Screen("audit_log")
    object Events : Screen("events")
    object RagDocuments : Screen("rag_documents")
    object McpServers : Screen("mcp_servers")
    object MqttSettings : Screen("mqtt_settings")
    object Research : Screen("research")
    object Files : Screen("files")
    object TelegramSettings : Screen("telegram_settings")

}

@OptIn(ExperimentalAnimationApi::class)
@Composable
fun PaiNavigation(
    navController: NavHostController = rememberAnimatedNavController(),
    startDestination: String = Screen.ChatList.route
) {
    AnimatedNavHost(
        navController = navController,
        startDestination = startDestination
    ) {
        // Главный экран чатов - без анимации при старте
        composable(
            route = Screen.ChatList.route,
            enterTransition = { null },
            exitTransition = { null },
            popEnterTransition = { NavigationAnimations.fadeInAnim },
            popExitTransition = { NavigationAnimations.fadeOutAnim }
        ) {
            ChatListScreen(
                navController = navController,
                onChatClick = { chatId ->
                    navController.navigate(Screen.ChatDetail.createRoute(chatId))
                }
            )
        }
        
        // Экран деталей чата - слайд горизонтально
        composable(
            route = Screen.ChatDetail.route,
            enterTransition = { NavigationAnimations.slideInHorizontalAnim },
            exitTransition = { NavigationAnimations.slideOutHorizontalAnim },
            popEnterTransition = { NavigationAnimations.slideInHorizontalReverseAnim },
            popExitTransition = { NavigationAnimations.slideOutHorizontalReverseAnim }
        ) { backStackEntry ->
            val chatId = backStackEntry.arguments?.getString("chatId") ?: ""
            ChatDetailScreen(chatId = chatId, navController = navController)
        }
        
        // Главный экран настроек - fade анимация
        composable(
            route = Screen.Settings.route,
            enterTransition = { NavigationAnimations.fadeInAnim },
            exitTransition = { NavigationAnimations.fadeOutAnim },
            popEnterTransition = { NavigationAnimations.fadeInAnim },
            popExitTransition = { NavigationAnimations.fadeOutAnim }
        ) {
            SettingsScreen(navController = navController)
        }

        composable(
            route = Screen.ApprovalSettings.route,
            enterTransition = { NavigationAnimations.slideInHorizontalAnim },
            exitTransition = { NavigationAnimations.slideOutHorizontalAnim },
            popEnterTransition = { NavigationAnimations.slideInHorizontalReverseAnim },
            popExitTransition = { NavigationAnimations.slideOutHorizontalReverseAnim }
        ) {
            ApprovalSettingsScreen(navController = navController)
        }

        composable(
            route = Screen.AgentPermissions.route,
            enterTransition = { NavigationAnimations.slideInHorizontalAnim },
            exitTransition = { NavigationAnimations.slideOutHorizontalAnim },
            popEnterTransition = { NavigationAnimations.slideInHorizontalReverseAnim },
            popExitTransition = { NavigationAnimations.slideOutHorizontalReverseAnim }
        ) {
            AgentPermissionsScreen(navController = navController)
        }

        composable(
            route = Screen.AgentEval.route,
            enterTransition = { NavigationAnimations.slideInHorizontalAnim },
            exitTransition = { NavigationAnimations.slideOutHorizontalAnim },
            popEnterTransition = { NavigationAnimations.slideInHorizontalReverseAnim },
            popExitTransition = { NavigationAnimations.slideOutHorizontalReverseAnim }
        ) {
            AgentEvalScreen(navController = navController)
        }

        composable(
            route = Screen.RightsSettings.route,
            enterTransition = { NavigationAnimations.slideInHorizontalAnim },
            exitTransition = { NavigationAnimations.slideOutHorizontalAnim },
            popEnterTransition = { NavigationAnimations.slideInHorizontalReverseAnim },
            popExitTransition = { NavigationAnimations.slideOutHorizontalReverseAnim }
        ) {
            RightsSettingsScreen(navController = navController)
        }

        composable(
            route = Screen.Events.route,
            enterTransition = { NavigationAnimations.slideInHorizontalAnim },
            exitTransition = { NavigationAnimations.slideOutHorizontalAnim },
            popEnterTransition = { NavigationAnimations.slideInHorizontalReverseAnim },
            popExitTransition = { NavigationAnimations.slideOutHorizontalReverseAnim }
        ) {
            EventsScreen(navController = navController)
        }

        composable(
            route = Screen.AuditLog.route,
            enterTransition = { NavigationAnimations.slideInHorizontalAnim },
            exitTransition = { NavigationAnimations.slideOutHorizontalAnim },
            popEnterTransition = { NavigationAnimations.slideInHorizontalReverseAnim },
            popExitTransition = { NavigationAnimations.slideOutHorizontalReverseAnim }
        ) {
            AuditLogScreen(navController = navController)
        }

        composable(
            route = Screen.RagDocuments.route,
            enterTransition = { NavigationAnimations.slideInHorizontalAnim },
            exitTransition = { NavigationAnimations.slideOutHorizontalAnim },
            popEnterTransition = { NavigationAnimations.slideInHorizontalReverseAnim },
            popExitTransition = { NavigationAnimations.slideOutHorizontalReverseAnim }
        ) {
            RagDocumentsScreen(navController = navController)
        }

        composable(
            route = Screen.Research.route,
            enterTransition = { NavigationAnimations.slideInHorizontalAnim },
            exitTransition = { NavigationAnimations.slideOutHorizontalAnim },
            popEnterTransition = { NavigationAnimations.slideInHorizontalReverseAnim },
            popExitTransition = { NavigationAnimations.slideOutHorizontalReverseAnim }
        ) {
            ResearchScreen(navController = navController)
        }

        composable(
            route = Screen.McpServers.route,
            enterTransition = { NavigationAnimations.slideInHorizontalAnim },
            exitTransition = { NavigationAnimations.slideOutHorizontalAnim },
            popEnterTransition = { NavigationAnimations.slideInHorizontalReverseAnim },
            popExitTransition = { NavigationAnimations.slideOutHorizontalReverseAnim }
        ) {
            McpServersScreen(navController = navController)
        }

        composable(
            route = Screen.MqttSettings.route,
            enterTransition = { NavigationAnimations.slideInHorizontalAnim },
            exitTransition = { NavigationAnimations.slideOutHorizontalAnim },
            popEnterTransition = { NavigationAnimations.slideInHorizontalReverseAnim },
            popExitTransition = { NavigationAnimations.slideOutHorizontalReverseAnim }
        ) {
            MqttSettingsScreen(navController = navController)
        }

        // Настройки провайдеров - слайд горизонтально
        composable(
            route = Screen.ProviderSettings.route,
            enterTransition = { NavigationAnimations.slideInHorizontalAnim },
            exitTransition = { NavigationAnimations.slideOutHorizontalAnim },
            popEnterTransition = { NavigationAnimations.slideInHorizontalReverseAnim },
            popExitTransition = { NavigationAnimations.slideOutHorizontalReverseAnim }
        ) {
            ProviderSettingsScreen(navController = navController)
        }
        
        // Список ролей - слайд горизонтально
        composable(
            route = Screen.RoleList.route,
            enterTransition = { NavigationAnimations.slideInHorizontalAnim },
            exitTransition = { NavigationAnimations.slideOutHorizontalAnim },
            popEnterTransition = { NavigationAnimations.slideInHorizontalReverseAnim },
            popExitTransition = { NavigationAnimations.slideOutHorizontalReverseAnim }
        ) {
            RoleListScreen(
                onBackClick = { navController.popBackStack() }
            )
        }
        
        // Экран камеры - слайд снизу (как модальное окно)
        composable(
            route = Screen.Camera.route,
            enterTransition = { NavigationAnimations.slideInVerticalAnim },
            exitTransition = { NavigationAnimations.slideOutVerticalAnim },
            popEnterTransition = { NavigationAnimations.slideInVerticalAnim },
            popExitTransition = { NavigationAnimations.slideOutVerticalAnim }
        ) {
            CameraScreen(navController = navController)
        }
        
        // Настройки веб-поиска - слайд горизонтально
        composable(
            route = Screen.WebSearchSettings.route,
            enterTransition = { NavigationAnimations.slideInHorizontalAnim },
            exitTransition = { NavigationAnimations.slideOutHorizontalAnim },
            popEnterTransition = { NavigationAnimations.slideInHorizontalReverseAnim },
            popExitTransition = { NavigationAnimations.slideOutHorizontalReverseAnim }
        ) {
            WebSearchSettingsScreen(navController = navController)
        }
        
        // Настройки внешнего вида - слайд горизонтально
        composable(
            route = Screen.AppearanceSettings.route,
            enterTransition = { NavigationAnimations.slideInHorizontalAnim },
            exitTransition = { NavigationAnimations.slideOutHorizontalAnim },
            popEnterTransition = { NavigationAnimations.slideInHorizontalReverseAnim },
            popExitTransition = { NavigationAnimations.slideOutHorizontalReverseAnim }
        ) {
            AppearanceSettingsScreen(navController = navController)
        }
        composable(route = Screen.ProactiveSettings.route) {
            ProactiveSettingsScreen(onBack = { navController.popBackStack() })
        }
        
        // Экран "О приложении" - слайд горизонтально
        composable(
            route = Screen.About.route,
            enterTransition = { NavigationAnimations.slideInHorizontalAnim },
            exitTransition = { NavigationAnimations.slideOutHorizontalAnim },
            popEnterTransition = { NavigationAnimations.slideInHorizontalReverseAnim },
            popExitTransition = { NavigationAnimations.slideOutHorizontalReverseAnim }
        ) {
            AboutScreen(navController = navController)
        }

        // Встроенная справка: общая база знаний с навыком app_help
        composable(
            route = Screen.Help.route,
            enterTransition = { NavigationAnimations.slideInHorizontalAnim },
            exitTransition = { NavigationAnimations.slideOutHorizontalAnim },
            popEnterTransition = { NavigationAnimations.slideInHorizontalReverseAnim },
            popExitTransition = { NavigationAnimations.slideOutHorizontalReverseAnim }
        ) {
            AppHelpScreen(navController = navController)
        }

        // Log Terminal
        composable(
            route = Screen.LogTerminal.route
        ) {
            LogTerminalScreen(navController = navController)
        }
        
        // Экран управления памятью - fade анимация
        composable(
            route = Screen.Projects.route,
            enterTransition = { NavigationAnimations.fadeInAnim },
            exitTransition = { NavigationAnimations.fadeOutAnim }
        ) {
            ProjectListScreen(navController = navController)
        }

        composable(
            route = Screen.MemoryManagement.route,
            enterTransition = { NavigationAnimations.fadeInAnim },
            exitTransition = { NavigationAnimations.fadeOutAnim },
            popEnterTransition = { NavigationAnimations.fadeInAnim },
            popExitTransition = { NavigationAnimations.fadeOutAnim }
        ) {
            MemoryManagementScreen(navController = navController)
        }

        // Scheduler tasks screen
        composable(
            route = Screen.SchedulerTasks.route,
            enterTransition = { NavigationAnimations.slideInHorizontalAnim },
            exitTransition = { NavigationAnimations.slideOutHorizontalAnim },
            popEnterTransition = { NavigationAnimations.slideInHorizontalReverseAnim },
            popExitTransition = { NavigationAnimations.slideOutHorizontalReverseAnim }
        ) {
            SchedulerTasksScreen(navController = navController)
        }

        // Журнал задач агента: план, шаги, evidence
        composable(
            route = Screen.AgentTasks.route,
            enterTransition = { NavigationAnimations.slideInHorizontalAnim },
            exitTransition = { NavigationAnimations.slideOutHorizontalAnim },
            popEnterTransition = { NavigationAnimations.slideInHorizontalReverseAnim },
            popExitTransition = { NavigationAnimations.slideOutHorizontalReverseAnim }
        ) {
            AgentTaskHistoryScreen(navController = navController)
        }

        // Skill store screen
        composable(
            route = Screen.SkillStore.route,
            enterTransition = { NavigationAnimations.slideInHorizontalAnim },
            exitTransition = { NavigationAnimations.slideOutHorizontalAnim },
            popEnterTransition = { NavigationAnimations.slideInHorizontalReverseAnim },
            popExitTransition = { NavigationAnimations.slideOutHorizontalReverseAnim }
        ) {
            SkillStoreScreen(navController = navController)
        }
        composable(
            route = Screen.RouterSettings.route,
            enterTransition = { NavigationAnimations.fadeInAnim },
            exitTransition = { NavigationAnimations.fadeOutAnim },
            popEnterTransition = { NavigationAnimations.fadeInAnim },
            popExitTransition = { NavigationAnimations.fadeOutAnim }
        ) {
            RouterSettingsScreen(navController = navController)
        }

        composable(
            route = Screen.HomeDashboard.route,
            enterTransition = { NavigationAnimations.slideInHorizontalAnim },
            exitTransition = { NavigationAnimations.slideOutHorizontalAnim },
            popEnterTransition = { NavigationAnimations.slideInHorizontalReverseAnim },
            popExitTransition = { NavigationAnimations.slideOutHorizontalReverseAnim }
        ) {
            HomeDashboardScreen(navController = navController)
        }

        composable(
            route = Screen.SmartRouterSettings.route,
            enterTransition = { NavigationAnimations.slideInHorizontalAnim },
            exitTransition = { NavigationAnimations.slideOutHorizontalAnim },
            popEnterTransition = { NavigationAnimations.slideInHorizontalReverseAnim },
            popExitTransition = { NavigationAnimations.slideOutHorizontalReverseAnim }
        ) {
            SmartRouterSettingsScreen(navController = navController)
        }

        composable(
            route = Screen.ManufacturerSettings.route,
            enterTransition = { NavigationAnimations.slideInHorizontalAnim },
            exitTransition = { NavigationAnimations.slideOutHorizontalAnim },
            popEnterTransition = { NavigationAnimations.slideInHorizontalReverseAnim },
            popExitTransition = { NavigationAnimations.slideOutHorizontalReverseAnim }
        ) {
            ManufacturerSettingsScreen(navController = navController)
        }

        composable(
            route = Screen.TelegramSettings.route,
            enterTransition = { NavigationAnimations.slideInHorizontalAnim },
            exitTransition = { NavigationAnimations.slideOutHorizontalAnim },
            popEnterTransition = { NavigationAnimations.slideInHorizontalReverseAnim },
            popExitTransition = { NavigationAnimations.slideOutHorizontalReverseAnim }
        ) {
            TelegramSettingsScreen(navController = navController)
        }

        composable(
            route = Screen.Files.route,
            enterTransition = { NavigationAnimations.slideInHorizontalAnim },
            exitTransition = { NavigationAnimations.slideOutHorizontalAnim },
            popEnterTransition = { NavigationAnimations.slideInHorizontalReverseAnim },
            popExitTransition = { NavigationAnimations.slideOutHorizontalReverseAnim }
        ) {
            FileBrowserScreen(navController = navController)
        }

        composable(
            route = Screen.VoiceSettings.route,
            enterTransition = { NavigationAnimations.fadeInAnim },
            exitTransition = { NavigationAnimations.fadeOutAnim },
            popEnterTransition = { NavigationAnimations.fadeInAnim },
            popExitTransition = { NavigationAnimations.fadeOutAnim }
        ) {
            VoiceSettingsScreen(
                onNavigateBack = { navController.navigateUp() }
            )
        }

        // Экран разрешений (онбординг при первом запуске) — без анимации возврата
        composable(
            route = Screen.Permissions.route,
            enterTransition = { null },
            exitTransition = { null },
            popEnterTransition = { NavigationAnimations.fadeInAnim },
            popExitTransition = { NavigationAnimations.fadeOutAnim }
        ) {
            PermissionsScreen(
                onComplete = {
                    navController.navigate(Screen.ChatList.route) {
                        popUpTo(Screen.Permissions.route) { inclusive = true }
                    }
                },
                onSkip = {
                    navController.navigate(Screen.ChatList.route) {
                        popUpTo(Screen.Permissions.route) { inclusive = true }
                    }
                }
            )
        }

        // Экран разрешений из меню настроек — возвращает назад
        composable(
            route = Screen.PermissionsSettings.route,
            enterTransition = { NavigationAnimations.slideInHorizontalAnim },
            exitTransition = { NavigationAnimations.slideOutHorizontalAnim },
            popEnterTransition = { NavigationAnimations.slideInHorizontalReverseAnim },
            popExitTransition = { NavigationAnimations.slideOutHorizontalReverseAnim }
        ) {
            PermissionsScreen(
                onComplete = { navController.popBackStack() },
                onSkip = { navController.popBackStack() }
            )
        }

    }
}
