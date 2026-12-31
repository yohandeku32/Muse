package com.yohandeku.muse.perf

import androidx.benchmark.macro.*
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test

class PlayerBenchmark {
    @get:Rule val rule=MacrobenchmarkRule()

    @Test fun openQueueClose() = rule.measureRepeated(
        packageName="com.yohandeku.muse",
        metrics=listOf(FrameTimingMetric()),
        compilationMode=CompilationMode.Partial(baselineProfileMode=BaselineProfileMode.Require),
        iterations=3,
        setupBlock={
            pressHome()
            startActivityAndWait()
            check(device.wait(Until.hasObject(By.desc("Play / Pause")),10000))
        }
    ) {
        val x=device.displayWidth/2
        val h=device.displayHeight
        val y=device.findObject(By.desc("Play / Pause")).visibleCenter.y
        device.swipe(x,y,x,h/5,32)
        Thread.sleep(600)
        val header=checkNotNull(device.wait(Until.findObject(By.text("Up Next")),3000))
        device.swipe(x,header.visibleCenter.y,x,h/3,32)
        Thread.sleep(600)
        check(device.wait(Until.hasObject(By.text(java.util.regex.Pattern.compile("[0-9]+ songs?"))),3000)) { "Queue did not expand" }
        device.pressBack()
        Thread.sleep(600)
        device.swipe(x,h/4,x,h*94/100,32)
        Thread.sleep(600)
        check(device.wait(Until.hasObject(By.desc("Play / Pause")),3000)) { "Player did not minimize" }
    }
}
