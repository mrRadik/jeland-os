package ru.jeland.os

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import ru.jeland.os.core.*
import ru.jeland.os.data.updates.GitHubUpdateCodec
import androidx.core.content.FileProvider
import androidx.test.platform.app.InstrumentationRegistry
import ru.jeland.os.data.DiagnosticsExporter
import java.io.File
import java.util.zip.ZipInputStream

/** Codec fixtures only: no network requests, APK downloads or installer starts. */
@RunWith(AndroidJUnit4::class)
class AppUpdateCodecInstrumentation {
    @Test fun installerPermissionAndProviderBoundaryAreDeclared() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val authority="${context.packageName}.updates"
        val provider=context.packageManager.resolveContentProvider(authority,0)!!
        assertFalse(provider.exported);assertTrue(provider.grantUriPermissions)
        @Suppress("DEPRECATION")
        val permissions=context.packageManager.getPackageInfo(context.packageName,android.content.pm.PackageManager.GET_PERMISSIONS).requestedPermissions.orEmpty()
        assertTrue("android.permission.REQUEST_INSTALL_PACKAGES" in permissions)
        val ready=FileProvider.getUriForFile(context,authority,File(context.filesDir,"updates/ready/qa-test.apk"))
        assertEquals("content",ready.scheme);assertTrue(ready.path!!.startsWith("/verified_update/"))
        for(path in listOf("updates/staging/qa-test.apk","logs/qa-test.log","updates/ready/../staging/qa-test.apk")) {
            try {FileProvider.getUriForFile(context,authority,File(context.filesDir,path));fail("Must not expose $path")}
            catch(_:IllegalArgumentException){}
        }
    }
    @Test fun pendingMetadataRoundtripsExactlyAndRejectsOtherHosts() {
        val m=AppUpdateManifest(1,"ru.jeland.os",71,"0.9.30",30,"JelandOS-0.9.30.apk",100,"a".repeat(64))
        val c=AppUpdateCandidate(m,UpdateAsset(m.apkName,"https://github.com/mrRadik/jeland-os/releases/download/v0.9.30/${m.apkName}",100),"v0.9.30")
        assertEquals(c,GitHubUpdateCodec.restore(GitHubUpdateCodec.pending(c)))
        val legacy=JSONObject(GitHubUpdateCodec.pending(c)).apply {remove("channel")}
        assertEquals(c,GitHubUpdateCodec.restore(legacy.toString()))
        val diagnostic=c.copy(channel=AppUpdateChannel.DIAGNOSTIC)
        assertEquals(diagnostic,GitHubUpdateCodec.restore(GitHubUpdateCodec.pending(diagnostic)))
        try {GitHubUpdateCodec.restore(GitHubUpdateCodec.pending(c).replace("github.com","example.com"));fail("Other host")}
        catch(_:IllegalArgumentException){}
        val invalid=GitHubUpdateCodec.manifestJson(m).put("sha256","")
        try {GitHubUpdateCodec.manifest(invalid);fail("Missing digest")}
        catch(_:IllegalArgumentException){}
    }
    @Test fun metadataWithoutRequiredFieldsIsNotAnEmptySuccessfulUpdate() {
        try {GitHubUpdateCodec.manifest(JSONObject("{}"));fail("Missing metadata")}
        catch(_:org.json.JSONException){}
    }
    @Test fun exportedZipContainsClusterFeedDiagnostics() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val link=VehicleLinkState(clusterTelemetry=QnxClusterTelemetry(
            attemptedAtMillis=1_500,error="Native PPS LIST: 426",interruptedAtMillis=1_000))
        val saved=DiagnosticsExporter.save(context,link)
        try {
            val metadata=context.contentResolver.openInputStream(saved.uri)!!.use {input->
                ZipInputStream(input).use {zip->
                    assertEquals("diagnostics.json",zip.nextEntry.name)
                    JSONObject(zip.readBytes().toString(Charsets.UTF_8))
                }
            }
            val cluster=metadata.getJSONObject("clusterFeed")
            assertEquals(1_000L,cluster.getLong("interruptedAtElapsedMillis"))
            assertEquals("Native PPS LIST: 426",cluster.getString("error"))
        }finally {context.contentResolver.delete(saved.uri,null,null)}
    }
}
