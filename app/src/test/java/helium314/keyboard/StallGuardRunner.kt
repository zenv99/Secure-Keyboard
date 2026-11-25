// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard

import org.junit.runners.model.FrameworkMethod
import org.junit.runners.model.Statement
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.util.Timer
import java.util.TimerTask

/**
 * Robolectric stays on its own thread. JUnit's Timeout rule moves the test
 * onto another thread and then Looper.prepare() throws. This runner only
 * watches: at 90s it prints every stack (the CI log is the thread dump),
 * and at 3 minutes it halts a worker that is actually deadlocked.
 * Halting fails that Gradle test task, so the deadline stays above the
 * corpus tests, which type hundreds of words through the IME.
 */
class StallGuardRunner(testClass: Class<*>) : RobolectricTestRunner(testClass) {
    override fun methodBlock(method: FrameworkMethod): Statement {
        val inner = super.methodBlock(method)
        return object : Statement() {
            override fun evaluate() {
                val timer = Timer("stall-${method.name}", true)
                timer.schedule(object : TimerTask() {
                    override fun run() {
                        val dump = buildString {
                            append("STALL DUMP ").append(method.declaringClass.name)
                                .append('.').append(method.name).append('\n')
                            for ((thread, stack) in Thread.getAllStackTraces()) {
                                append('"').append(thread.name).append("\" ").append(thread.state).append('\n')
                                for (frame in stack) append("    at ").append(frame).append('\n')
                                append('\n')
                            }
                        }
                        System.err.println(dump)
                        try {
                            File("build").mkdirs()
                            File("build/stall-${method.name}.txt").writeText(dump)
                        } catch (_: Exception) {
                        }
                    }
                }, 90_000)
                timer.schedule(object : TimerTask() {
                    override fun run() {
                        System.err.println("STALL HALT ${method.name}")
                        Runtime.getRuntime().halt(3)
                    }
                }, 180_000)
                try {
                    inner.evaluate()
                } finally {
                    timer.cancel()
                }
            }
        }
    }
}
