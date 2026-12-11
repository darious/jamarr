package com.jamarr.android.auth

/** The slice of persistence [com.jamarr.android.data.JamarrCookieJar] needs, so it can be unit-tested without a Context. */
interface CookieStore {
    suspend fun loadCookies(): Set<String>
    suspend fun saveCookies(cookies: Collection<String>)
}
