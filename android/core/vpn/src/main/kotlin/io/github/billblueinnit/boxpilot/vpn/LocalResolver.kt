package io.github.billblueinnit.boxpilot.vpn

import android.net.DnsResolver
import android.net.Network
import android.os.CancellationSignal
import android.system.ErrnoException
import io.nekohasekai.libbox.ExchangeContext
import io.nekohasekai.libbox.LocalDNSTransport
import java.net.InetAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The core's "local" DNS server: the system resolver of the network underneath,
 * so direct lookups never loop back into the tunnel.
 */
internal class LocalResolver(private val network: NetworkMonitor) : LocalDNSTransport {
    private val executor: Executor = Executors.newCachedThreadPool()

    override fun raw() = true

    override fun exchange(ctx: ExchangeContext, message: ByteArray) = query(ctx) { signal, answer ->
        DnsResolver.getInstance().rawQuery(
            this, message, DnsResolver.FLAG_NO_RETRY, executor, signal,
            answer { reply: ByteArray -> ctx.rawSuccess(reply) },
        )
    }

    override fun lookup(ctx: ExchangeContext, network: String, domain: String) = query(ctx) { signal, answer ->
        val callback = answer { reply: List<InetAddress> ->
            ctx.success(reply.mapNotNull { it.hostAddress }.joinToString("\n"))
        }
        val resolver = DnsResolver.getInstance()
        when {
            network.endsWith("4") ->
                resolver.query(this, domain, DnsResolver.TYPE_A, DnsResolver.FLAG_NO_RETRY, executor, signal, callback)
            network.endsWith("6") ->
                resolver.query(this, domain, DnsResolver.TYPE_AAAA, DnsResolver.FLAG_NO_RETRY, executor, signal, callback)
            else -> resolver.query(this, domain, DnsResolver.FLAG_NO_RETRY, executor, signal, callback)
        }
    }

    /** Hands a system query its callback; exactly one outcome reaches the core. */
    private class Answer(private val ctx: ExchangeContext) {
        val done = CountDownLatch(1)
        private val finished = AtomicBoolean(false)

        fun finish(report: () -> Unit) {
            if (finished.compareAndSet(false, true)) report()
            done.countDown()
        }

        operator fun <T : Any> invoke(success: (T) -> Unit) = object : DnsResolver.Callback<T> {
            override fun onAnswer(answer: T, rcode: Int) = finish {
                if (rcode == 0) success(answer) else ctx.errorCode(rcode)
            }

            override fun onError(error: DnsResolver.DnsException) = finish {
                val cause = error.cause
                if (cause is ErrnoException) ctx.errnoCode(cause.errno) else ctx.errorCode(SERVFAIL)
            }
        }
    }

    private fun query(ctx: ExchangeContext, start: Network.(CancellationSignal, Answer) -> Unit) {
        val underlying = network.current ?: error("no network")
        val answer = Answer(ctx)
        val signal = CancellationSignal()
        ctx.onCancel {
            signal.cancel()
            answer.finish {}
        }
        try {
            underlying.start(signal, answer)
            // libbox expects the result before this returns.
            if (!answer.done.await(10, TimeUnit.SECONDS)) signal.cancel()
        } finally {
            answer.finish { ctx.errorCode(SERVFAIL) }
        }
    }

    private companion object {
        const val SERVFAIL = 2
    }
}
