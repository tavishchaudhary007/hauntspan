package com.watchage.ui

/**
 * What the screens need from the app shell: demo mode, watch access and the app version.
 * Kept in one object so Home (first run) and About (settings) use the same switches.
 */
data class AppControls(
    val isDemoMode: Boolean = false,
    /** True once Samsung Health access is granted. */
    val watchConnected: Boolean = false,
    val onGrantAccess: () -> Unit = {},
    val onSetDemoMode: (Boolean) -> Unit = {},
    val versionName: String = "",
    /** Spec health-connect-source HC-1.4: where the numbers come from ("Samsung Health", "Health Connect"), or empty. */
    val dataSource: String = ""
) {
    /** Nothing to show yet: no watch access and no demo. Home shows its first-run state. */
    val isFirstRun: Boolean get() = !isDemoMode && !watchConnected
}
