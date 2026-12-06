package io.github.alvaroq.nfcdocumentreader.trustlist

import io.github.alvaroq.nfcdocumentreader.MasterListVerifier
import io.github.alvaroq.nfcdocumentreader.TrustAnchors
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days

/**
 * Where a master list is published and who must have signed it.
 *
 * @param name a short name of your choice, used for the files kept on the
 * device: lower-case letters, digits and hyphens.
 * @param url the https address of the list.
 * @param issuerCertificates DER X.509 certificates of the publisher (its
 * CSCA), which you ship with your application. The signer of the list must
 * be issued by one of them: this is what ties the list to its publisher.
 */
public class MasterListSource(public val name: String, public val url: String, issuerCertificates: List<ByteArray>) {
    public val issuerCertificates: List<ByteArray> = issuerCertificates.map { it.copyOf() }

    init {
        require(name.isNotEmpty() && name.length <= 40 && name.all { it in 'a'..'z' || it in '0'..'9' || it == '-' }) {
            "The name must be 1 to 40 lower-case letters, digits or hyphens"
        }
        require(url.startsWith("https://")) { "The list must be downloaded over https" }
        require(this.issuerCertificates.isNotEmpty()) { "At least one issuer certificate is needed to verify the list" }
    }

    override fun toString(): String = "MasterListSource(name=$name, url=$url, issuers=${issuerCertificates.size})"
}

/** Why a list could not be downloaded, verified or kept. */
public enum class TrustListFailure {
    /** No answer, an answer other than the list, or a list over the size limit. */
    DOWNLOAD_FAILED,

    /** The list was refused by the verifier: signature, signer, issuer, dates or format. */
    NOT_VERIFIED,

    /** The verified list could not be written to the device. */
    STORAGE_FAILED,
}

public sealed class TrustListResult {
    /**
     * A verified list.
     *
     * @property fetchedAtEpochSeconds when the list was downloaded, by the
     * clock of the device. It is not when the list was issued: an older
     * genuine list downloaded today carries today's date, and a wrong clock
     * moves it.
     * @property refreshed true when it was downloaded by this call, false
     * when it is the list kept on the device.
     * @property refreshFailure why a newer list could not be obtained or
     * kept, when that was tried and failed; the anchors are still verified.
     */
    public class Available internal constructor(
        public val trustAnchors: TrustAnchors.Certificates,
        public val fetchedAtEpochSeconds: Long,
        public val refreshed: Boolean,
        public val refreshFailure: TrustListFailure?,
    ) : TrustListResult()

    /** No verified list: the trust-chain check of a read stays not available. */
    public class Unavailable internal constructor(public val reason: TrustListFailure) : TrustListResult()

    /** The anchors for `ReadOptions.trustAnchors`: [TrustAnchors.None] when there is no verified list. */
    public fun trustAnchorsOrNone(): TrustAnchors = when (this) {
        is Available -> trustAnchors
        is Unavailable -> TrustAnchors.None
    }
}

internal fun interface Download {
    /** The body of a successful https answer, or null. */
    suspend fun get(url: String): ByteArray?
}

internal class StoredList(val bytes: ByteArray, val fetchedAtEpochSeconds: Long)

internal interface ListStorage {
    fun read(name: String): StoredList?
    fun write(name: String, list: StoredList): Boolean
    fun delete(name: String)
}

/**
 * Obtains trust anchors from a master list: downloads it, verifies it and
 * keeps it on the device until it is due for refresh.
 *
 * Nothing is used unverified. The kept list is verified again on every
 * [load], so a file changed on the device never becomes a trust anchor, and
 * a list whose signer has expired stops being used. The request carries no
 * data about any document or person.
 */
public class TrustListLoader internal constructor(
    private val source: MasterListSource,
    private val verifier: MasterListVerifier,
    private val download: Download,
    private val storage: ListStorage,
    private val refreshAfter: Duration,
    private val clock: () -> Long,
) {
    /**
     * Returns the kept list when it is younger than the refresh period,
     * otherwise downloads a new one. When the download or its verification
     * fails, an older kept list that still verifies is returned, with the
     * failure in [TrustListResult.Available.refreshFailure].
     */
    public suspend fun load(): TrustListResult {
        val now = clock()
        // A storage that throws counts as an empty one: a load never throws for it.
        val kept = runCatching { storage.read(source.name) }.getOrNull()
        val keptCertificates = kept?.let { verified(it.bytes, now) }
        if (kept != null && keptCertificates == null) runCatching { storage.delete(source.name) }
        if (kept != null && keptCertificates != null && now - kept.fetchedAtEpochSeconds in 0 until refreshAfter.inWholeSeconds) {
            return TrustListResult.Available(keptCertificates, kept.fetchedAtEpochSeconds, refreshed = false, refreshFailure = null)
        }
        fun withoutANewList(failure: TrustListFailure): TrustListResult =
            if (kept != null && keptCertificates != null) {
                TrustListResult.Available(keptCertificates, kept.fetchedAtEpochSeconds, refreshed = false, refreshFailure = failure)
            } else {
                TrustListResult.Unavailable(failure)
            }

        val bytes = try {
            download.get(source.url)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        } ?: return withoutANewList(TrustListFailure.DOWNLOAD_FAILED)
        val certificates = verified(bytes, now) ?: return withoutANewList(TrustListFailure.NOT_VERIFIED)
        val written = runCatching { storage.write(source.name, StoredList(bytes, now)) }.getOrDefault(false)
        return TrustListResult.Available(
            certificates, now, refreshed = true,
            refreshFailure = if (written) null else TrustListFailure.STORAGE_FAILED,
        )
    }

    private fun verified(bytes: ByteArray, now: Long): TrustAnchors.Certificates? {
        val certificates = runCatching { verifier.verify(bytes, source.issuerCertificates, now) }.getOrNull()
        return if (certificates.isNullOrEmpty()) null else TrustAnchors.Certificates(certificates)
    }

    public companion object {
        /** The largest answer accepted from a download, in bytes. */
        public const val MAX_DOWNLOAD_BYTES: Int = 16 * 1024 * 1024
    }
}

/**
 * @param cacheDirectory a directory private to the application, where the
 * verified list is kept between runs. It is created when missing.
 * @param refreshAfter how old the kept list may be before a new one is
 * downloaded. Publishers issue a new list every few weeks.
 */
public fun TrustListLoader(
    source: MasterListSource,
    verifier: MasterListVerifier,
    cacheDirectory: String,
    refreshAfter: Duration = 7.days,
): TrustListLoader = TrustListLoader(source, verifier, platformDownload(), platformStorage(cacheDirectory), refreshAfter, ::nowEpochSeconds)

internal expect fun platformDownload(): Download
internal expect fun platformStorage(directory: String): ListStorage
internal expect fun nowEpochSeconds(): Long
