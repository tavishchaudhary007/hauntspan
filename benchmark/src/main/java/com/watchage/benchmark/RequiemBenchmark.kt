package com.watchage.benchmark

import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.ExperimentalMetricApi
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private const val PACKAGE = "com.watchage"

/** Opens Trends, then the Requiem, and plays 10 s (spec requiem-screen-cls RQ-3.8). Needs a phone. */
internal fun MacrobenchmarkScope.openRequiemAndPlay(seconds: Long = 10) {
    pressHome()
    startActivityAndWait()
    device.findObject(By.text("Trends"))?.click()
    device.wait(Until.hasObject(By.res("requiem_doorway")), 5_000)
    device.findObject(By.res("requiem_doorway"))?.click()
    device.wait(Until.hasObject(By.res("requiem_play")), 5_000)
    device.findObject(By.res("requiem_play"))?.click()
    Thread.sleep(seconds * 1000)
    device.findObject(By.res("requiem_play"))?.click()
}

@RunWith(AndroidJUnit4::class)
class RequiemBenchmark {
    @get:Rule val rule = MacrobenchmarkRule()

    @OptIn(ExperimentalMetricApi::class)
    @Test fun openRequiemAndPlayTenSeconds() = rule.measureRepeated(
        packageName = PACKAGE,
        metrics = listOf(FrameTimingMetric()),
        compilationMode = CompilationMode.Partial(),
        startupMode = StartupMode.WARM,
        iterations = 3
    ) { openRequiemAndPlay() }
}

/** Writes the Baseline Profile for Trends and the Requiem screen. Copy the output into app/src/main/baseline-prof.txt. */
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {
    @get:Rule val rule = BaselineProfileRule()

    @Test fun trendsAndRequiem() = rule.collect(packageName = PACKAGE) {
        openRequiemAndPlay(seconds = 4)
        device.pressBack()
        device.findObject(By.scrollable(true))?.scroll(androidx.test.uiautomator.Direction.DOWN, 1f)
    }
}
