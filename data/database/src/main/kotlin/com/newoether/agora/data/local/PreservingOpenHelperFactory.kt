package com.newoether.agora.data.local

import android.database.sqlite.SQLiteDatabaseCorruptException
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory

/** Abort the framework's delete-and-reopen sequence before it can replace the only copy. */
internal fun abortCorruptOpen(): Nothing =
    throw SQLiteDatabaseCorruptException("Agora database corruption; automatic deletion is disabled")

internal object PreservingOpenHelperFactory : SupportSQLiteOpenHelper.Factory {
    override fun create(configuration: SupportSQLiteOpenHelper.Configuration): SupportSQLiteOpenHelper {
        val protected = SupportSQLiteOpenHelper.Configuration.builder(configuration.context)
            .name(configuration.name)
            .noBackupDirectory(configuration.useNoBackupDirectory)
            .allowDataLossOnRecovery(false)
            .callback(PreservingCallback(configuration.callback))
            .build()
        return FrameworkSQLiteOpenHelperFactory().create(protected)
    }
}

internal class PreservingCallback(private val delegate: SupportSQLiteOpenHelper.Callback) :
    SupportSQLiteOpenHelper.Callback(delegate.version) {
    override fun onConfigure(db: SupportSQLiteDatabase) = delegate.onConfigure(db)
    override fun onCreate(db: SupportSQLiteDatabase) = delegate.onCreate(db)
    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) =
        delegate.onUpgrade(db, oldVersion, newVersion)
    override fun onDowngrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) =
        delegate.onDowngrade(db, oldVersion, newVersion)
    override fun onOpen(db: SupportSQLiteDatabase) = delegate.onOpen(db)
    override fun onCorruption(db: SupportSQLiteDatabase) = abortCorruptOpen()
}
