package edu.msudenver.cs.jdnss;

import java.nio.charset.StandardCharsets;
import java.security.spec.ECParameterSpec;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class DnssecValidator {
    private static final Map<Integer, DnssecAlgorithm> ALGORITHMS = new HashMap<>();

    static {
        // The numbers are IANA's DNSSEC algorithm numbers (RFC 8624).
        registerRSAAlgorithm(5, "SHA1withRSA");     // RSASHA1
        registerRSAAlgorithm(7, "SHA1withRSA");     // RSASHA1-NSEC3-SHA1: the same, for NSEC3 zones (RFC 5155)
        registerRSAAlgorithm(8, "SHA256withRSA");   // RSASHA256 (RFC 5702)
        registerRSAAlgorithm(10, "SHA512withRSA");  // RSASHA512 (RFC 5702)

        registerECDSAAlgorithm(13, "SHA256withECDSA", "secp256r1");  // RFC 6605
        registerECDSAAlgorithm(14, "SHA384withECDSA", "secp384r1");
    }

    private DnssecValidator() {
    }

    public static boolean validate(final RRSIG rrsig, final List<? extends RR> rrset,
                                   final List<DNSKEYRR> dnssecKeys) throws DnssecValidationException {
        validateTimestamp(rrsig);

        final DNSKEYRR signingKey = findSigningKey(rrsig, dnssecKeys);
        if (signingKey == null) {
            throw new DnssecValidationException(
                    "No signing key found for RRSIG (keyTag=" + rrsig.getKeyTag() + ")"
            );
        }

        final DnssecAlgorithm algorithm = getAlgorithm(signingKey.getAlgorithm());
        if (algorithm == null) {
            throw new DnssecValidationException(
                    "Unsupported DNSSEC algorithm: " + signingKey.getAlgorithm()
            );
        }

        final byte[] canonicalForm = RRsetCanonicalizer.buildCanonicalForm(rrsig, rrset);

        byte[] signature;
        try {
            signature = Base64.getDecoder().decode(rrsig.getSignature().getBytes(StandardCharsets.UTF_8));
        } catch (IllegalArgumentException e) {
            throw new DnssecValidationException("Invalid Base64 encoding in RRSIG signature", e);
        }

        byte[] publicKeyMaterial;
        try {
            publicKeyMaterial = Base64.getDecoder().decode(signingKey.getPublicKey().getBytes(StandardCharsets.UTF_8));
        } catch (IllegalArgumentException e) {
            throw new DnssecValidationException("Invalid Base64 encoding in DNSKEY public key", e);
        }

        return algorithm.verify(publicKeyMaterial, canonicalForm, signature);
    }

    private static void validateTimestamp(final RRSIG rrsig) throws DnssecValidationException {
        final long now = System.currentTimeMillis() / 1000;

        // The times are unsigned 32-bit numbers of seconds (RFC 4034 section
        // 3.1.5), which an int holds as negative after January 2038.
        final long inception = Integer.toUnsignedLong(rrsig.getSignatureInception());
        final long expiration = Integer.toUnsignedLong(rrsig.getSignatureExpiration());

        if (inception > now) {
            throw new DnssecValidationException(
                    "Signature not yet valid (inception: " + rrsig.getSignatureInception() + ", now: " + now + ")"
            );
        }

        if (expiration < now) {
            throw new DnssecValidationException(
                    "Signature expired (expiration: " + rrsig.getSignatureExpiration() + ", now: " + now + ")"
            );
        }
    }

    private static DNSKEYRR findSigningKey(final RRSIG rrsig, final List<DNSKEYRR> dnssecKeys) {
        for (final DNSKEYRR key : dnssecKeys) {
            if (key.getAlgorithm() == rrsig.getAlgorithm() &&
                key.calculateKeyTag() == rrsig.getKeyTag()) {
                return key;
            }
        }
        return null;
    }

    private static DnssecAlgorithm getAlgorithm(final int algorithmCode) {
        return ALGORITHMS.get(algorithmCode);
    }

    private static void registerRSAAlgorithm(final int code, final String signatureAlgorithm) {
        ALGORITHMS.put(code, new DnssecAlgorithmRSA(code, signatureAlgorithm));
    }

    private static void registerECDSAAlgorithm(final int code, final String signatureAlgorithm,
                                               final String curveName) {
        try {
            final java.security.spec.ECGenParameterSpec ecSpec = new java.security.spec.ECGenParameterSpec(curveName);
            final java.security.KeyPairGenerator kpg = java.security.KeyPairGenerator.getInstance("EC");
            kpg.initialize(ecSpec);
            final ECParameterSpec parameterSpec = ((java.security.interfaces.ECKey) kpg.generateKeyPair().getPublic()).getParams();
            ALGORITHMS.put(code, new DnssecAlgorithmECDSA(code, signatureAlgorithm, parameterSpec));
        } catch (Exception e) {
            throw new RuntimeException("Failed to register ECDSA algorithm " + code, e);
        }
    }
}
