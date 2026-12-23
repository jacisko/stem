package sk.awantech.stem.core.net

import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import java.time.Duration
import java.util.concurrent.TimeUnit

/** The kinds of traffic, sharing one connection pool. */
object HttpClients {
    // A silent retry could deliver a turn twice; the caller finds out what happened instead.
    private val base = OkHttpClient.Builder()
        .retryOnConnectionFailure(false)
        // A redirect would carry the request somewhere the user did not pair with.
        .followRedirects(false)
        .followSslRedirects(false)
        // There is only one server, and a call holds a slot until it is answered, which can
        // take minutes: the default of 5 per host would queue everything behind a few.
        .dispatcher(Dispatcher().apply { maxRequestsPerHost = 16 })
        // The server closes a connection after 5 s idle. A call that goes out on one
        // it is closing fails, and with retries off it stays failed, so idle
        // connections are dropped well before then, with room for a slow round trip.
        .connectionPool(ConnectionPool(5, 3, TimeUnit.SECONDS))
        .build()

    /** A handler may legitimately block for minutes, so only a very long wait fails it. */
    fun rpc(): OkHttpClient = bounded(Duration.ofSeconds(600))

    fun pair(): OkHttpClient = bounded(Duration.ofSeconds(30))

    /** A large file on a slow link has no overall limit: it fails only when it stops moving. */
    fun upload(): OkHttpClient = base.newBuilder()
        .connectTimeout(Duration.ofSeconds(15))
        .readTimeout(Duration.ofSeconds(60))
        .writeTimeout(Duration.ofSeconds(60))
        .build()

    /** The event stream has no overall limit: it fails only when nothing arrives for [silenceMs]. */
    fun events(silenceMs: Long = 60_000): OkHttpClient = base.newBuilder()
        .connectTimeout(Duration.ofSeconds(15))
        .readTimeout(Duration.ofMillis(silenceMs))
        .build()

    private fun bounded(limit: Duration): OkHttpClient = base.newBuilder()
        .callTimeout(limit)
        .readTimeout(limit)
        .writeTimeout(limit)
        .build()
}
