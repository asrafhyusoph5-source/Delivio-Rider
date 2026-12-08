package com.example.data.firebase

import android.content.Context
import com.example.DelivioApplication
import com.example.R
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore

object FirebaseClientProvider {
    const val EXPECTED_PROJECT_ID = "delivio-371d3"
    const val EXPECTED_DATABASE_ID = "(default)"

    fun getDefaultApp(context: Context): FirebaseApp {
        val appCtx = context.applicationContext ?: context
        DelivioApplication.ensureFirebase(appCtx)
        return FirebaseApp.getInstance()
    }

    fun getFirestore(context: Context): FirebaseFirestore {
        val appCtx = context.applicationContext ?: context
        val app = getDefaultApp(appCtx)
        val configuredDbId = readConfiguredDatabaseId(appCtx)
        return if (configuredDbId.isEmpty() || configuredDbId == EXPECTED_DATABASE_ID) {
            FirebaseFirestore.getInstance(app)
        } else {
            FirebaseFirestore.getInstance(app, configuredDbId)
        }
    }

    fun getAuth(context: Context): FirebaseAuth {
        val appCtx = context.applicationContext ?: context
        val app = getDefaultApp(appCtx)
        return FirebaseAuth.getInstance(app)
    }

    fun readConfiguredDatabaseId(context: Context): String {
        val appCtx = context.applicationContext ?: context
        return try {
            appCtx.getString(R.string.firestore_database_id).trim()
        } catch (_: Throwable) {
            ""
        }
    }

    /**
     * Inspects the actual databaseId bound to a FirebaseFirestore instance.
     * Falls back cleanly across SDK versions without throwing.
     */
    fun resolveFirestoreDatabaseId(firestore: FirebaseFirestore, defaultApp: FirebaseApp?): String {
        val fromSdk = try {
            val getter = firestore.javaClass.methods.firstOrNull {
                it.name == "getDatabaseId" && it.parameterCount == 0
            }
            val rawDbId = getter?.invoke(firestore) ?: run {
                val field = firestore.javaClass.declaredFields.firstOrNull { it.name == "databaseId" }
                field?.isAccessible = true
                field?.get(firestore)
            }
            when (rawDbId) {
                is String -> rawDbId.trim()
                null -> null
                else -> {
                    val innerGetter = rawDbId.javaClass.methods.firstOrNull {
                        it.name == "getDatabaseId" && it.parameterCount == 0
                    }
                    (innerGetter?.invoke(rawDbId) as? String)?.trim() ?: rawDbId.toString().trim()
                }
            }
        } catch (_: Throwable) {
            null
        }
        if (!fromSdk.isNullOrBlank()) return fromSdk

        if (defaultApp != null) {
            val defaultDb = try {
                FirebaseFirestore.getInstance(defaultApp)
            } catch (_: Throwable) {
                null
            }
            if (defaultDb != null && firestore === defaultDb) {
                return EXPECTED_DATABASE_ID
            }
        }
        return readConfiguredDatabaseId(firestore.app.applicationContext).ifBlank { EXPECTED_DATABASE_ID }
    }
}
