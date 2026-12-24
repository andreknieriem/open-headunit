package com.andrerinas.openheadunit.connection.carplaynative

/** Gives the signer for one authentication, so its certificate, major and signature come from one identity. */
fun interface CarPlaySignerSource {
    fun identity(): CarPlaySigner
}

/** The Apple identity a CarPlay session signs with. No byte goes to a phone in this stage. */
interface CarPlaySigner : CarPlaySignerSource {
    override fun identity(): CarPlaySigner = this

    /** 2 is RSA with SHA-1, 3 is ECDSA P-256 with SHA-256. */
    fun protocolMajor(): Int

    /** DER PKCS#7, sent to the phone unchanged. */
    fun certificate(): ByteArray

    /** Signs a digest the caller already made. A signer never hashes it again. */
    fun sign(challenge: ByteArray): ByteArray
}

/** A chip or a Link that did not answer or refused. A bad argument is an IllegalArgumentException. */
open class SignerException(message: String) : Exception(message)

/** The thread was interrupted in a chip wait: the session is ending, and the chip is not at fault. */
class SignerInterruptedException : SignerException("interrupted while the MFi chip worked")

/** The part answered and gave data that is no certificate. */
class NoCertificateException(message: String) : SignerException(message)

/** Null when [block] fails. An interrupt passes through. */
internal inline fun <T> signerOrNull(block: () -> T): T? = try {
    block()
} catch (e: SignerInterruptedException) {
    throw e
} catch (e: SignerException) {
    null
}

/** The challenge sizes the chip and the Link service accept. */
object MfiLimits {
    const val CHALLENGE_MIN = 1
    const val CHALLENGE_MAX = 128
}
