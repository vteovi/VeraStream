package com.verastream.app.navigation

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.verastream.core.common.encodeRouteArg
import com.verastream.feature.browse.BrowseScreen
import com.verastream.feature.detail.DetailScreen
import com.verastream.feature.home.HomeScreen
import com.verastream.feature.library.LibraryScreen
import com.verastream.feature.player.PlayerActivity
import com.verastream.feature.search.SearchScreen
import com.verastream.feature.settings.SettingsScreen
import com.verastream.feature.settings.SourcesScreen
import com.verastream.feature.sync.SyncScreen

object Routes {
    const val HOME = "home"
    const val SEARCH = "search?sourceId={sourceId}&keyword={keyword}"
    const val LIBRARY = "library"
    const val SOURCES = "sources"
    const val SETTINGS = "settings"
    const val SYNC = "sync"
    const val DETAIL = "detail/{sourceId}/{vodId}?title={title}"
    const val BROWSE = "browse/{sourceId}?title={title}"

    /** 详情页带上片名：详情取不到时可以直接用它去聚合搜索。 */
    fun detail(sourceId: Long, vodId: String, title: String = "") =
        "detail/$sourceId/${encodeRouteArg(vodId)}?title=${android.net.Uri.encode(title)}"

    /**
     * 搜索页：传入站点 id 表示只搜这一个源，不传则全站聚合搜索；
     * [keyword] 非空时进页面直接开始搜索（详情页没内容时的兜底跳转）。
     */
    fun search(sourceId: Long? = null, keyword: String = "") =
        "search?sourceId=${sourceId ?: -1L}&keyword=${android.net.Uri.encode(keyword)}"

    fun browse(sourceId: Long, title: String) =
        "browse/$sourceId?title=${android.net.Uri.encode(title)}"
}

@Composable
fun VeraNavHost() {
    val navController = rememberNavController()
    val context = LocalContext.current

    NavHost(navController = navController, startDestination = Routes.HOME) {
        composable(Routes.HOME) {
            HomeScreen(
                onOpenDetail = { sourceId, vodId, title ->
                    navController.navigate(Routes.detail(sourceId, vodId, title))
                },
                onSearchVod = { name -> navController.navigate(Routes.search(keyword = name)) },
                onOpenBrowse = { sourceId, name -> navController.navigate(Routes.browse(sourceId, name)) },
                onOpenSearch = { navController.navigate(Routes.search()) },
                onOpenSources = { navController.navigate(Routes.SOURCES) },
                onOpenSettings = { navController.navigate(Routes.SETTINGS) },
                onOpenLibrary = { navController.navigate(Routes.LIBRARY) },
            )
        }

        composable(
            route = Routes.SEARCH,
            arguments = listOf(
                navArgument("sourceId") {
                    type = NavType.LongType
                    defaultValue = -1L
                },
                navArgument("keyword") {
                    type = NavType.StringType
                    defaultValue = ""
                },
            ),
        ) {
            SearchScreen(
                onBack = { navController.popBackStack() },
                onOpenDetail = { sourceId, vodId, title ->
                    navController.navigate(Routes.detail(sourceId, vodId, title))
                },
                onSearchVod = { name -> navController.navigate(Routes.search(keyword = name)) },
            )
        }

        composable(Routes.LIBRARY) {
            LibraryScreen(
                onBack = { navController.popBackStack() },
                onOpenDetail = { sourceId, vodId, title ->
                    navController.navigate(Routes.detail(sourceId, vodId, title))
                },
            )
        }

        composable(Routes.SOURCES) {
            SourcesScreen(
                onBack = { navController.popBackStack() },
            )
        }

        composable(Routes.SETTINGS) {
            SettingsScreen(
                onBack = { navController.popBackStack() },
                onOpenSync = { navController.navigate(Routes.SYNC) },
            )
        }

        composable(Routes.SYNC) {
            SyncScreen(onBack = { navController.popBackStack() })
        }

        composable(
            route = Routes.DETAIL,
            arguments = listOf(
                navArgument("sourceId") { type = NavType.LongType },
                navArgument("vodId") { type = NavType.StringType },
                navArgument("title") {
                    type = NavType.StringType
                    defaultValue = ""
                },
            ),
        ) { entry ->
            DetailScreen(
                title = entry.arguments?.getString("title").orEmpty(),
                onBack = { navController.popBackStack() },
                onPlay = { target -> context.startPlayer(target) },
                onOpenSearch = { keyword ->
                    // 详情取不到内容时直接跳到聚合搜索，并把详情页从返回栈里摘掉，
                    // 免得用户按返回又回到同一个空白页
                    navController.navigate(Routes.search(keyword = keyword)) {
                        popUpTo(Routes.DETAIL) { inclusive = true }
                    }
                },
            )
        }

        composable(
            route = Routes.BROWSE,
            arguments = listOf(
                navArgument("sourceId") { type = NavType.LongType },
                navArgument("title") {
                    type = NavType.StringType
                    defaultValue = ""
                },
            ),
        ) { entry ->
            val sourceId = entry.arguments?.getLong("sourceId") ?: 0L
            BrowseScreen(
                title = entry.arguments?.getString("title").orEmpty(),
                onBack = { navController.popBackStack() },
                onOpenDetail = { sourceId2, vodId, title ->
                    navController.navigate(Routes.detail(sourceId2, vodId, title))
                },
                onSearchVod = { name -> navController.navigate(Routes.search(keyword = name)) },
                onOpenSearch = { navController.navigate(Routes.search(sourceId)) },
            )
        }
    }
}

private fun Context.startPlayer(target: com.verastream.core.model.PlaybackTarget) {
    startActivity(PlayerActivity.createIntent(this, target))
}
