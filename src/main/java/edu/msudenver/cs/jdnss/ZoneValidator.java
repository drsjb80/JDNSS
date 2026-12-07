package edu.msudenver.cs.jdnss;

import org.apache.logging.log4j.Logger;

import java.util.ArrayList;
import java.util.List;

final class ZoneValidator {
    // The server's own logger, so --logLevel governs these too.
    private static final Logger logger = JDNSS.logger;

    private ZoneValidator() {
    }

    static ValidationResult validate(final RRCode rrsetType, final String rrsetName,
                                     final List<? extends RR> rrset, final Zone zone) {
        // --dnssecValidationEnabled: otherwise signatures aren't checked.
        if (!JDNSS.settings().dnssecValidationEnabled()) {
            return ValidationResult.UNSIGNED;
        }

        // A zone keeps signatures apart from the records they sign, so look
        // there as well as among the records given.
        final List<RR> candidates = new ArrayList<>(rrset);
        candidates.addAll(zone.get(RRCode.RRSIG, rrsetName));
        final List<RRSIG> rrsigs = findRRSIGsForRRset(rrsetType, rrsetName, candidates);
        if (rrsigs.isEmpty()) {
            logger.debug("No RRSIG found for {} {}", rrsetType, rrsetName);
            return ValidationResult.UNSIGNED;
        }

        final List<DNSKEYRR> dnskeys = zone.getDNSKEYs();
        if (dnskeys == null || dnskeys.isEmpty()) {
            logger.debug("No DNSKEY records in zone {} for {}", zone.getName(), rrsetName);
            return ValidationResult.UNVERIFIED;
        }

        for (final RRSIG rrsig : rrsigs) {
            try {
                if (ZoneValidator.verifyRRSIG(rrsig, rrset, dnskeys)) {
                    logger.debug("DNSSEC validation PASSED for {} {}", rrsetType, rrsetName);
                    return ValidationResult.VALID;
                }
            } catch (DnssecValidationException e) {
                logger.warn("DNSSEC validation FAILED for {} {}: {}", rrsetType, rrsetName, e.getMessage());
                return ValidationResult.INVALID;
            }
        }

        logger.warn("No valid RRSIG signatures found for {} {}", rrsetType, rrsetName);
        return ValidationResult.INVALID;
    }

    private static List<RRSIG> findRRSIGsForRRset(final RRCode rrsetType, final String rrsetName,
                                                   final List<? extends RR> allRecords) {
        final List<RRSIG> rrsigs = new ArrayList<>();

        for (final RR rr : allRecords) {
            if (rr instanceof RRSIG) {
                final RRSIG rrsig = (RRSIG) rr;
                if (rrsig.typeCovered() == rrsetType && rrsig.name().equalsIgnoreCase(rrsetName)) {
                    rrsigs.add(rrsig);
                }
            }
        }

        return rrsigs;
    }

    private static boolean verifyRRSIG(final RRSIG rrsig, final List<? extends RR> rrset,
                                       final List<DNSKEYRR> dnskeys) throws DnssecValidationException {
        final List<RR> rrsetWithoutRRSIG = new ArrayList<>();
        for (final RR rr : rrset) {
            if (!(rr instanceof RRSIG)) {
                rrsetWithoutRRSIG.add(rr);
            }
        }

        try {
            return DnssecValidator.validate(rrsig, rrsetWithoutRRSIG, dnskeys);
        } catch (DnssecValidationException e) {
            throw e;
        } catch (Exception e) {
            throw new DnssecValidationException("Unexpected error during DNSSEC validation", e);
        }
    }
}
