package com.newoether.agora.api

import java.security.cert.CertPathValidatorException
import java.security.cert.CertificateException
import java.security.cert.CertificateExpiredException
import java.security.cert.CertificateNotYetValidException
import java.security.cert.PKIXReason
import javax.net.ssl.SSLPeerUnverifiedException

/** Stable diagnostic without echoing a certificate, endpoint or an arbitrary nested message. */
fun Throwable.certificateFailureDetail(): String? {
    val visited = mutableSetOf<Throwable>()
    val causes = generateSequence(this) { it.cause }.takeWhile(visited::add).toList()
    val reason = causes.filterIsInstance<CertPathValidatorException>().firstOrNull()?.reason
    return when {
        reason == CertPathValidatorException.BasicReason.EXPIRED || causes.any { it is CertificateExpiredException } ->
            "Certificate expired. Check the certificate validity and device time."
        reason == CertPathValidatorException.BasicReason.NOT_YET_VALID || causes.any { it is CertificateNotYetValidException } ->
            "Certificate not yet valid. Check the certificate validity and device time."
        reason == PKIXReason.NO_TRUST_ANCHOR || causes.any {
            it.message?.contains("Trust anchor for certification path not found", true) == true
        } -> "Certificate chain has no trusted root. Check the server chain and trusted CAs."
        reason is PKIXReason || reason is CertPathValidatorException.BasicReason &&
            reason != CertPathValidatorException.BasicReason.UNSPECIFIED -> "Certificate chain validation failed ($reason)."
        causes.any { it is SSLPeerUnverifiedException && it.message == "Android certificate store unavailable" } ->
            "Android certificate store unavailable."
        causes.any { it is SSLPeerUnverifiedException && it.message == "Provider certificate approval changed" } ->
            "Provider certificate approval changed."
        causes.any { it is SSLPeerUnverifiedException } -> "TLS peer verification failed. Check the hostname and certificate."
        causes.any { it is CertificateException || it is CertPathValidatorException ||
            it.message.equals("Chain validation failed", true) || it.message.equals("Chain verification failed", true) } ->
            "Certificate chain validation failed."
        else -> null
    }
}
