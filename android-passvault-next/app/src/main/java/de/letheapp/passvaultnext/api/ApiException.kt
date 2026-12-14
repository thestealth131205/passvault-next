package de.letheapp.passvaultnext.api

/** Wirft die Nextcloud-API einen Fehler (nicht 2xx), wird er hierher als typisierte Exception übersetzt. */
class ApiException(
    val status: Int,
    val code: String,
    message: String? = null,
) : Exception(message ?: code)
