package de.letheapp.passvaultnext.api

import java.io.IOException

/**
 * Wirft die Nextcloud-API einen Fehler (nicht 2xx), wird er hierher als typisierte Exception
 * übersetzt. Muss von [IOException] erben, nicht von [Exception]: Sie wird innerhalb eines
 * OkHttp-[okhttp3.Interceptor] geworfen, und OkHttp rethrowed dort jede Nicht-IOException nach dem
 * Aufruf von `onFailure` noch einmal auf dem Dispatcher-Thread, was den gesamten Prozess crasht.
 */
class ApiException(
    val status: Int,
    val code: String,
    message: String? = null,
) : IOException(message ?: code)
