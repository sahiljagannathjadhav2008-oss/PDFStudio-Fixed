package com.sahiljadhav.pdfstudio.ui

import androidx.compose.runtime.Composable
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.sahiljadhav.pdfstudio.ui.about.AboutScreen
import com.sahiljadhav.pdfstudio.ui.about.LicensesScreen
import com.sahiljadhav.pdfstudio.ui.home.HomeScreen
import com.sahiljadhav.pdfstudio.ui.theme.ThemeMode
import com.sahiljadhav.pdfstudio.ui.tool.ScanScreen
import com.sahiljadhav.pdfstudio.ui.tool.Tool
import com.sahiljadhav.pdfstudio.ui.tool.ToolScreen

@Composable
fun AppNav(mode: ThemeMode, onMode: (ThemeMode) -> Unit) {
    val nav = rememberNavController()
    NavHost(nav, startDestination = "home") {
        composable("home") {
            HomeScreen(onTool = { if (it == Tool.SCAN) nav.navigate("scan") else nav.navigate("tool/${it.id}") }, onAbout = { nav.navigate("about") })
        }
        composable("tool/{toolId}") {
            ToolScreen(onBack = { nav.popBackStack() })
        }
        composable("scan") {
            ScanScreen(onBack = { nav.popBackStack() })
        }
        composable("about") {
            AboutScreen(mode, onMode, onBack = { nav.popBackStack() }, onLicenses = { nav.navigate("licenses") })
        }
        composable("licenses") {
            LicensesScreen(onBack = { nav.popBackStack() })
        }
    }
}
