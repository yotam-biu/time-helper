package com.yotam.timehelper

import android.content.Context
import android.content.SharedPreferences

class DriveSync(context: Context, private val store: ScheduleStore) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    var folderId: String?
        get() = prefs.getString(KEY_FOLDER, null)
        set(value) = prefs.edit().putString(KEY_FOLDER, value).apply()

    var dataFileId: String?
        get() = prefs.getString(KEY_DATA_FILE, null)
        set(value) = prefs.edit().putString(KEY_DATA_FILE, value).apply()

    var icsFileId: String?
        get() = prefs.getString(KEY_ICS_FILE, null)
        set(value) = prefs.edit().putString(KEY_ICS_FILE, value).apply()

    val folderUrl: String? get() = folderId?.let(DriveClient::folderLink)

    /** Pull newer remote data if any, then push local snapshot + .ics export. */
    fun sync(accessToken: String): String {
        val drive = DriveClient(accessToken)
        val folder = folderId?.takeIf { it.isNotBlank() }
            ?: drive.findOrCreateFolder(DriveClient.FOLDER_NAME).also { folderId = it }

        var dataId = dataFileId ?: drive.findFileInFolder(folder, DriveClient.DATA_FILE)
        if (dataId != null) {
            try {
                store.importSnapshot(org.json.JSONObject(drive.downloadText(dataId)))
            } catch (e: DriveException) {
                if (e.code == 404) {
                    dataId = null
                    dataFileId = null
                } else {
                    throw e
                }
            }
        }

        dataFileId = drive.createOrUpdateText(
            folderId = folder,
            fileId = dataId,
            name = DriveClient.DATA_FILE,
            mimeType = "application/json",
            text = store.toSnapshotJson().toString(2),
        )

        val icsId = icsFileId ?: drive.findFileInFolder(folder, DriveClient.ICS_FILE)
        icsFileId = drive.createOrUpdateText(
            folderId = folder,
            fileId = icsId,
            name = DriveClient.ICS_FILE,
            mimeType = "text/calendar",
            text = store.toIcs(),
        )

        return folder
    }

    companion object {
        private const val PREFS = "drive_sync"
        private const val KEY_FOLDER = "folder_id"
        private const val KEY_DATA_FILE = "data_file_id"
        private const val KEY_ICS_FILE = "ics_file_id"
    }
}
