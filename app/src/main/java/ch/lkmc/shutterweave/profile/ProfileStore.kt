package ch.lkmc.shutterweave.profile

import android.content.Context
import android.util.AtomicFile
import org.json.JSONObject
import ch.lkmc.shutterweave.core.CaptureMode
import ch.lkmc.shutterweave.core.DeviceProfile
import ch.lkmc.shutterweave.core.ModeEvidence
import ch.lkmc.shutterweave.core.ProfileKey
import ch.lkmc.shutterweave.core.QualificationState
import java.io.File
import java.security.MessageDigest

/** Private profile storage. This store does not itself qualify a mode. */
class ProfileStore(context: Context) {
    private val directory=File(context.filesDir,"profiles")
    private fun identity(key: ProfileKey)=JSONObject().apply {
        put("model",key.model); put("firmware",key.firmware); put("camera",key.camera); put("format",key.format)
        put("width",key.width); put("height",key.height); put("preview",key.preview); put("pattern",key.requestPattern)
    }
    private fun path(key: ProfileKey): AtomicFile {
        // Length-delimited fields avoid aliases due to delimiters in model or firmware strings.
        val canonical=listOf(key.model,key.firmware,key.camera,key.format,key.width.toString(),key.height.toString(),key.preview.toString(),key.requestPattern)
            .joinToString("") { "${it.toByteArray(Charsets.UTF_8).size}:$it" }
        val digest=MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it.toInt() and 255) }
        return AtomicFile(File(directory,"$digest.json"))
    }
    fun load(key: ProfileKey): DeviceProfile {
        val evidence=mutableMapOf<CaptureMode,ModeEvidence>()
        try {
            val bytes=path(key).openRead().use { it.readBytesLimited(64*1024) }
            val data=JSONObject(bytes.toString(Charsets.UTF_8)); require(data.getInt("schema")==1)
            val id=data.getJSONObject("identity")
            require(id.getString("model")==key.model && id.getString("firmware")==key.firmware && id.getString("camera")==key.camera && id.getString("format")==key.format && id.getInt("width")==key.width && id.getInt("height")==key.height && id.getBoolean("preview")==key.preview && id.getString("pattern")==key.requestPattern)
            val modes=data.getJSONObject("modes")
            for(mode in CaptureMode.entries) if(modes.has(mode.name)) {
                val entry=modes.getJSONObject(mode.name); val state=QualificationState.valueOf(entry.getString("state")); require(state != QualificationState.QUALIFIED); evidence[mode]=ModeEvidence(state,entry.getString("reason"))
            }
        } catch (_: Exception) { evidence.clear() }
        return DeviceProfile(key,evidence)
    }
    fun save(key: ProfileKey, evidence: Map<CaptureMode,ModeEvidence>) {
        // Accepted scene evidence belongs in ReleaseProfileStore.
        require(evidence.values.none { it.state == QualificationState.QUALIFIED }) {
            "Diagnostic profiles only store delivery observations"
        }
        check(directory.isDirectory || directory.mkdirs()) { "Cannot create profile directory" }
        val modes=JSONObject(); for((mode,entry) in evidence) modes.put(mode.name,JSONObject().put("state",entry.state.name).put("reason",entry.reason))
        val bytes=JSONObject().put("schema",1).put("identity",identity(key)).put("modes",modes).toString().toByteArray(Charsets.UTF_8)
        require(bytes.size<=64*1024)
        val file=path(key); val stream=file.startWrite()
        try { stream.write(bytes); file.finishWrite(stream) } catch(e: Exception) { file.failWrite(stream); throw e }
    }
    private fun java.io.InputStream.readBytesLimited(limit: Int): ByteArray {
        val out=java.io.ByteArrayOutputStream(); val buffer=ByteArray(4096)
        while(true) { val n=read(buffer); if(n<0) break; require(out.size()+n<=limit); out.write(buffer,0,n) }
        return out.toByteArray()
    }
}
