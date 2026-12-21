package com.srm.manager.data

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RunProcessTest {

    /**
     * ShizukuRemoteProcess inherits Process.waitFor(timeout, unit), whose default
     * calls exitValue() and does not catch IllegalArgumentException. A running
     * remote command therefore throws from the timed wait.
     */
    private class ShizukuLikeProcess(
        private val output: String,
        private val error: String = "",
        private val exit: Int,
        private val delayMs: Long,
        private val failWait: Boolean = false,
    ) : Process() {
        val stdin = ByteArrayOutputStream()
        val stdinClosed = AtomicBoolean(false)
        val destroyed = AtomicBoolean(false)
        @Volatile var exited = false

        override fun getOutputStream(): OutputStream = object : OutputStream() {
            override fun write(b: Int) = stdin.write(b)
            override fun write(b: ByteArray, off: Int, len: Int) = stdin.write(b, off, len)
            override fun close() {
                stdinClosed.set(true)
            }
        }
        override fun getInputStream(): InputStream = ByteArrayInputStream(output.toByteArray())
        override fun getErrorStream(): InputStream = ByteArrayInputStream(error.toByteArray())

        override fun waitFor(): Int {
            Thread.sleep(delayMs)
            if (failWait) throw IllegalStateException("Shizuku binder disconnected")
            exited = true
            return exit
        }

        override fun waitFor(timeout: Long, unit: TimeUnit): Boolean =
            throw IllegalArgumentException("process hasn't exited")

        override fun exitValue(): Int {
            if (!exited) throw IllegalArgumentException("process hasn't exited")
            return exit
        }

        override fun destroy() {
            exited = true
            destroyed.set(true)
        }
    }

    @Test
    fun timedWaitFallbackReadsOutputFromShizukuLikeProcess() {
        val process = ShizukuLikeProcess("OK pong uid=2000 sessions=1\n", exit = 0, delayMs = 80)
        val result = runProcess(process, null, 5_000)
        assertEquals(0, result.exit)
        assertTrue(result.stdout.contains("OK pong uid=2000 sessions=1"))
        assertEquals("", result.stderr)
        assertTrue("stdin must be closed with no input", process.stdinClosed.get())
        assertFalse(process.destroyed.get())
    }

    @Test
    fun stdinIsWrittenAndClosed() {
        val process = ShizukuLikeProcess("done", exit = 0, delayMs = 20)
        val result = runProcess(process, "line1\nline2\n", 5_000)
        assertEquals(0, result.exit)
        assertEquals("line1\nline2\n", process.stdin.toString("UTF-8"))
        assertTrue(process.stdinClosed.get())
    }

    @Test
    fun timeoutReturns124AndDestroysProcess() {
        val process = ShizukuLikeProcess("partial", error = "still running", exit = 0, delayMs = 5_000)
        val result = runProcess(process, null, 100)
        assertEquals(124, result.exit)
        assertTrue(result.stderr.contains("Command timed out after 0s."))
        assertTrue(result.stdout.contains("partial"))
        assertTrue(result.stderr.contains("still running"))
        assertTrue("timed out process must be destroyed", process.destroyed.get())
    }

    @Test
    fun interruptionReturns124AndDestroysProcess() {
        val process = ShizukuLikeProcess("partial", exit = 0, delayMs = 5_000)
        val result = AtomicReference<CommandResult?>()
        val worker = Thread {
            result.set(runProcess(process, null, 10_000))
        }
        worker.start()
        Thread.sleep(150)
        worker.interrupt()
        worker.join(3_000)
        assertFalse("runProcess must stop after interruption", worker.isAlive)
        Thread.interrupted() // clear the interrupt flag on the worker-side state
        val command = result.get()
        assertNotNull(command)
        assertEquals(124, command!!.exit)
        assertTrue(command.stderr.contains("Command interrupted."))
        assertTrue(process.destroyed.get())
    }

    @Test
    fun concurrentOutputDrainingAvoidsPipeDeadlock() {
        val chunk = 64 * 1024
        val outPipe = PipedOutputStream()
        val errPipe = PipedOutputStream()
        val process = object : Process() {
            val outIn = PipedInputStream(outPipe, 1024)
            val errIn = PipedInputStream(errPipe, 1024)
            override fun getOutputStream(): OutputStream = ByteArrayOutputStream()
            override fun getInputStream(): InputStream = outIn
            override fun getErrorStream(): InputStream = errIn
            override fun waitFor(): Int {
                // Alternates large writes to both pipes. A sequential drain would
                // block on the second pipe and hit the timeout.
                repeat(8) {
                    outPipe.write(ByteArray(chunk) { 'o'.code.toByte() })
                    outPipe.flush()
                    errPipe.write(ByteArray(chunk) { 'e'.code.toByte() })
                    errPipe.flush()
                }
                outPipe.close()
                errPipe.close()
                return 0
            }
            override fun waitFor(timeout: Long, unit: TimeUnit): Boolean = false
            override fun exitValue(): Int = 0
            override fun destroy() {}
        }
        val result = runProcess(process, null, 5_000)
        assertEquals(0, result.exit)
        assertEquals(8 * chunk, result.stdout.length)
        assertEquals(8 * chunk, result.stderr.length)
        assertTrue(result.stdout.all { it == 'o' })
        assertTrue(result.stderr.all { it == 'e' })
    }

    @Test
    fun waitFailureIsReportedAndNextCallRecovers() {
        val failing = ShizukuLikeProcess("", exit = 0, delayMs = 20, failWait = true)
        val first = runProcess(failing, null, 5_000)
        assertEquals(-1, first.exit)

        val working = ShizukuLikeProcess("OK", exit = 0, delayMs = 20)
        val second = runProcess(working, null, 5_000)
        assertEquals(0, second.exit)
        assertEquals("OK", second.stdout)
    }
}
