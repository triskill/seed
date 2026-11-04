package cz.trety.seed.broker

/** No provider strings, exceptions, causes, headers or bodies cross the runtime boundary. */
internal object ProviderErrorSanitizer {
    const val UPSTREAM = "{\"type\":\"error\",\"code\":\"UPSTREAM_FAILURE\"}\n"
    const val CANCELLED = "{\"type\":\"error\",\"code\":\"CANCELLED\"}\n"
    const val REJECTED = "{\"type\":\"error\",\"code\":\"REJECTED\"}\n"
}
