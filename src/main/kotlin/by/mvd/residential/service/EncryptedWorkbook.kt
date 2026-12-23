package by.mvd.residential.service

import org.apache.poi.poifs.crypt.*
import org.apache.poi.poifs.filesystem.POIFSFileSystem
import java.io.ByteArrayOutputStream

object EncryptedWorkbook {
    fun protect(contents: ByteArray, password: String): ByteArray = try {
        POIFSFileSystem().use { container ->
            val info = EncryptionInfo(EncryptionMode.agile, CipherAlgorithm.aes256, HashAlgorithm.sha512,
                256, -1, ChainingMode.cbc)
            info.encryptor.confirmPassword(password)
            info.encryptor.getDataStream(container).use { it.write(contents) }
            ByteArrayOutputStream().also(container::writeFilesystem).toByteArray()
        }
    } finally { contents.fill(0) }
}
