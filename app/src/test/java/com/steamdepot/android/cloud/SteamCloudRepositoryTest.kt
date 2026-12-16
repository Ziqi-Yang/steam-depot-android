package com.steamdepot.android.cloud

import com.google.protobuf.ByteString
import `in`.dragonbra.javasteam.enums.EResult
import `in`.dragonbra.javasteam.protobufs.steamclient.Enums.ECloudStoragePersistState
import `in`.dragonbra.javasteam.protobufs.steamclient.SteammessagesCloudSteamclient.CCloud_AppFileInfo
import `in`.dragonbra.javasteam.protobufs.steamclient.SteammessagesCloudSteamclient.CCloud_ClientFileDownload_Response
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class SteamCloudRepositoryTest {
    @Test
    fun `mapChangelistFiles leaves pathPrefix empty when path_prefix_index is absent (Slay the Spire 2 profile save)`() {
        val prefixes = listOf("profile1/saves/history", "profile1/saves")
        val runFile =
            CCloud_AppFileInfo
                .newBuilder()
                .setFileName("1794578240.run")
                .setPathPrefixIndex(0)
                .setRawFileSize(2448)
                .setTimeStamp(1794578240L)
                .setShaFile(ByteString.copyFrom(byteArrayOf(0x07, 0xB6.toByte())))
                .setPersistState(ECloudStoragePersistState.k_ECloudStoragePersistStatePersisted)
                .build()
        val prefsFile =
            CCloud_AppFileInfo
                .newBuilder()
                .setFileName("prefs.save")
                .setPathPrefixIndex(1)
                .setRawFileSize(351)
                .setTimeStamp(1794900000L)
                .setShaFile(ByteString.copyFrom(byteArrayOf(0x3E, 0x70)))
                .setPersistState(ECloudStoragePersistState.k_ECloudStoragePersistStatePersisted)
                .build()
        // Root-level file: path_prefix_index is NOT set in protobuf (hasPathPrefixIndex() == false, getPathPrefixIndex() == 0)
        val rootProfileFile =
            CCloud_AppFileInfo
                .newBuilder()
                .setFileName("profile.save")
                .setRawFileSize(49)
                .setTimeStamp(1794577980L)
                .setShaFile(ByteString.copyFrom(byteArrayOf(0x14, 0xD4.toByte())))
                .setPersistState(ECloudStoragePersistState.k_ECloudStoragePersistStatePersisted)
                .build()
        val forgottenFile =
            CCloud_AppFileInfo
                .newBuilder()
                .setFileName("deleted.save")
                .setRawFileSize(10)
                .setPersistState(ECloudStoragePersistState.k_ECloudStoragePersistStateForgotten)
                .build()

        val mapped =
            SteamCloudRepository.mapChangelistFiles(
                files = listOf(runFile, prefsFile, rootProfileFile, forgottenFile),
                pathPrefixes = prefixes,
            )

        assertEquals(3, mapped.size)

        val runEntry = mapped.first { it.filename == "1794578240.run" }
        assertEquals("profile1/saves/history", runEntry.pathPrefix)
        assertEquals("profile1/saves/history/1794578240.run", runEntry.fullCloudPath)
        assertEquals(1794578240_000L, runEntry.timestampMs)

        val prefsEntry = mapped.first { it.filename == "prefs.save" }
        assertEquals("profile1/saves", prefsEntry.pathPrefix)
        assertEquals("profile1/saves/prefs.save", prefsEntry.fullCloudPath)

        val profileEntry = mapped.first { it.filename == "profile.save" }
        assertEquals("", profileEntry.pathPrefix)
        assertEquals("profile.save", profileEntry.fullCloudPath)
        assertEquals("profile.save", profileEntry.normalizedRelativePath)
    }

    @Test
    fun `resolveDownloadTarget rejects non-OK EResult and empty url_host for non-empty files`() {
        val cloudFile = CloudFileEntry("profile.save", "", 49L, "14d4", 1_000L)
        val emptyBody = CCloud_ClientFileDownload_Response.newBuilder()

        try {
            SteamCloudRepository.resolveDownloadTarget(EResult.FileNotFound, emptyBody, cloudFile)
            fail("Expected failure for non-OK EResult")
        } catch (expected: IllegalStateException) {
            assertTrue(expected.message.orEmpty().contains("EResult.FileNotFound"))
            assertTrue(expected.message.orEmpty().contains("profile.save"))
        }

        try {
            SteamCloudRepository.resolveDownloadTarget(EResult.OK, emptyBody, cloudFile)
            fail("Expected failure for empty url_host on non-empty file")
        } catch (expected: IllegalStateException) {
            assertTrue(expected.message.orEmpty().contains("empty download host"))
        }
    }

    @Test
    fun `resolveDownloadTarget accepts legitimate zero-byte cloud file with empty url_host`() {
        val emptyCloudFile = CloudFileEntry("empty.flag", "", 0L, "", 1_000L)
        val emptyBody =
            CCloud_ClientFileDownload_Response
                .newBuilder()
                .setFileSize(0)
                .setRawFileSize(0)

        val target = SteamCloudRepository.resolveDownloadTarget(EResult.OK, emptyBody, emptyCloudFile)
        assertTrue(target is CloudDownloadTarget.EmptyFile)
    }

    @Test
    fun `resolveDownloadTarget builds valid HTTPS URL and headers`() {
        val cloudFile = CloudFileEntry("profile.save", "", 49L, "14d4", 1_000L)
        val body =
            CCloud_ClientFileDownload_Response
                .newBuilder()
                .setUseHttps(true)
                .setUrlHost("steamcloud-us.s3.amazonaws.com")
                .setUrlPath("/bucket/obj?sig=1")
                .setFileSize(49)
                .setRawFileSize(49)
                .addRequestHeaders(
                    CCloud_ClientFileDownload_Response.HTTPHeaders
                        .newBuilder()
                        .setName("X-Test")
                        .setValue("abc"),
                )

        val target = SteamCloudRepository.resolveDownloadTarget(EResult.OK, body, cloudFile)
        assertTrue(target is CloudDownloadTarget.HttpUrl)
        val http = target as CloudDownloadTarget.HttpUrl
        assertEquals("https://steamcloud-us.s3.amazonaws.com/bucket/obj?sig=1", http.url)
        assertEquals(listOf("X-Test" to "abc"), http.headers)
    }
}
