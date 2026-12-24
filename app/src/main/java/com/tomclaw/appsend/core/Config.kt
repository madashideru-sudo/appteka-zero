package com.tomclaw.appsend.core

const val PRIMARY_HOST: String = "appteka.store"
const val HOST_URL: String = "https://$PRIMARY_HOST"
// Built-in fallback list (primary first). Add purchased mirror root domains here;
// newer mirrors can also be pushed dynamically via StandByApi (status.php).
val BUILTIN_MIRRORS: List<String> = listOf(PRIMARY_HOST, "appteka.org")
const val STAND_BY_HOST_URL: String = "https://tomclaw.com"
