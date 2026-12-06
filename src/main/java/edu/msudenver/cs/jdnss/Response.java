package edu.msudenver.cs.jdnss;

import lombok.NonNull;
import lombok.ToString;
import org.apache.logging.log4j.Logger;

import java.util.*;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

enum ResponseSection {
    ANSWER, ADDITIONAL, AUTHORITY
}

@ToString
class Response {
    private final Logger logger = JDNSS.logger;
    private static final Set<RRCode> ADDRESS_QUERY_TYPES = EnumSet.of(RRCode.A, RRCode.AAAA);
    private static final Map.Entry<String, List<RR>> EMPTY_RESULT =
            Map.entry("", Collections.emptyList());

    private static final class SectionAppendPolicy {
        private final boolean skipWhenOverflow;
        private final Consumer<byte[]> sectionUpdater;
        private final Runnable counterIncrementer;

        private SectionAppendPolicy(final boolean skipWhenOverflow,
                                    final Consumer<byte[]> sectionUpdater,
                                    final Runnable counterIncrementer) {
            this.skipWhenOverflow = skipWhenOverflow;
            this.sectionUpdater = sectionUpdater;
            this.counterIncrementer = counterIncrementer;
        }
    }

    private final Header header;
    private byte[] additional;
    private int numAdditionals;
    private byte[] authority = new byte[0];
    private int numAuthorities;
    private Zone zone;
    private int minimum;
    private boolean DNSSEC = false;
    private byte[] responses = new byte[0];
    // What every client can take over UDP, with or without EDNS.
    private static final int MINIMUM_UDP_PAYLOAD = 512;
    private int maximumPayload = MINIMUM_UDP_PAYLOAD;
    private SOARR SOA;
    private final boolean UDP;
    private final Query query;
    private final OPTRR optRecord;
    private static final Set<RRCode> DATA_RR_TYPES = EnumSet.of(
            RRCode.A,
            RRCode.NS,
            RRCode.CNAME,
            RRCode.SOA,
            RRCode.PTR,
            RRCode.HINFO,
            RRCode.MX,
            RRCode.TXT,
            RRCode.AAAA,
            RRCode.DNSKEY,
            RRCode.RRSIG,
            RRCode.NSEC,
            RRCode.NSEC3,
            RRCode.NSEC3PARAM);

    private static final class ResolvedRecords {
        private final String name;
        private final List<RR> records;

        private ResolvedRecords(final String name, final List<RR> records) {
            this.name = name;
            this.records = records;
        }
    }

    Response(final Query query, final boolean UDP) {
        this.query = query;
        // Echo only the questions Query could actually read: a malformed
        // request may claim more than it holds.
        this.header = new Header(query.getHeader(), query.getQueries().length);
        this.UDP = UDP;

        /*
        Query marks its header FORMERR or NOTIMP when it can't treat the
        request as an ordinary query (for example, a COOKIE option of an
        impossible length, or a NOTIFY).  That error is the whole answer: no
        records, and no OPT record, since the request may not have had a
        usable one.
        */
        final int requestError = query.getHeader().getRcode();
        final boolean rejected = ErrorCodes.NOERROR.getCode() != requestError;
        this.optRecord = rejected ? null : query.getOptrr();

        if (ErrorCodes.NOTIMPL.getCode() == requestError) {
            header.markNotImplemented();
        } else if (rejected) {
            header.markFormatError();
        } else if (optRecord != null && optRecord.isBadVersion()) {
            // BADVERS: no records; our OPT record carries the error code.
            logger.debug("Answering BADVERS to an EDNS version we don't support");
        } else if (asksForZoneTransfer(query.getQueries())) {
            // JDNSS leaves zone transfers out on purpose.  A plain REFUSED
            // says so; answering the question normally would send a lone
            // SOA, which looks like a transfer that starts and never ends.
            header.markRefused();
        } else {
            for (Queries q : query.getQueries()) {
                if (!processQuery(q)) {
                    break;
                }
            }
        }

        finalizeHeader();
    }

    private static final int TYPE_IXFR = 251;
    private static final int TYPE_AXFR = 252;

    private static boolean asksForZoneTransfer(final Queries[] questions) {
        for (Queries q : questions) {
            final int type = q.getTypeCode();
            if (TYPE_AXFR == type || TYPE_IXFR == type) {
                return true;
            }
        }
        return false;
    }

    private boolean processQuery(final Queries q) {
        final String name = q.getName();
        final RRCode type = q.getType();

        if (!prepareQueryContext(name)) {
            return false;
        }

        if (!q.isKnownType()) {
            answerUnknownType(q.getTypeCode(), name);
            addAuthorities();
            addAdditionals();
            return true;
        }

        final ResolvedRecords resolvedRecords = resolveRecords(type, name);
        processResolvedRecords(resolvedRecords.name, type, resolvedRecords.records);

        addAuthorities();
        addAdditionals();
        return true;
    }

    private boolean prepareQueryContext(final String name) {
        if (!setZone(name)) {
            return false;
        }

        if (!setMinimum()) {
            return false;
        }

        applyOptRecordSettings();
        return true;
    }

    private ResolvedRecords resolveRecords(final RRCode type, final String name) {
        final Map.Entry<String, List<RR>> resolved = findRR(type, name);
        if (resolved.getValue().isEmpty()) {
            noResourceRecord();
            return new ResolvedRecords(name, Collections.emptyList());
        }

        return new ResolvedRecords(resolved.getKey(), resolved.getValue());
    }

    private void processResolvedRecords(final String name, final RRCode type,
                                        final List<RR> records) {
        final ValidationResult validation = validateIfDnssecEnabled(type, name, records);
        logValidationResult(validation, type, name);

        if (shouldRefuseUnsigned(validation)) {
            header.markServerError();
            return;
        }

        for (int i = 0; i < records.size(); i++) {
            final RR rr = records.get(i);
            final boolean firstRecord = i == 0;
            final boolean lastRecord = i == records.size() - 1;
            doOneRR(name, type, firstRecord, lastRecord, rr);
        }
    }

    private void applyOptRecordSettings() {
        if (optRecord != null) {
            DNSSEC = optRecord.isDNSSEC();
            // RFC 6891 section 6.2.3: a size below 512 is treated as 512.
            maximumPayload = Math.max(MINIMUM_UDP_PAYLOAD, optRecord.getPayloadSize());
        }
    }

    private void finalizeHeader() {
        if (optRecord != null) {
            header.incrementAdditionalCount();
        }
        header.build();
    }

    /*
    RFC 3597: we can't hold records of a type we don't recognize, so the
    answer is "no data" for a name that exists, or NXDOMAIN if it doesn't.
    Either way the SOA goes in the authority section, as for any other
    negative answer.
    */
    private void answerUnknownType(final int typeCode, final String name) {
        logger.debug("No records of unrecognized type " + typeCode + " for " + name);
        noResourceRecord();
        if (!nameHasAnyRecords(name)) {
            header.markNameError();
        }
    }

    private void noResourceRecord() {
        logger.traceEntry();
        authority = Utils.combine(authority, SOA.getBytes(zone.getName(), minimum));
        numAuthorities = 1;
        maybeAppendDnssecNegativeResponseMaterial();
        logger.traceExit();
    }

    private void maybeAppendDnssecNegativeResponseMaterial() {
        runIfDnssecEnabled(() -> {
            numAuthorities++;
            addDnssecAuthoritySignature(RRCode.SOA, zone.getName());
            addNSECRecords(zone.getName());
            addDnssecAuthoritySignature(RRCode.NSEC, zone.getName());
        });
    }

    private boolean isDnssecEnabled() {
        return DNSSEC;
    }

    private ValidationResult validateIfDnssecEnabled(final RRCode type, final String name,
                                                     final List<RR> records) {
        if (!isDnssecEnabled() || zone == null) {
            return ValidationResult.UNVERIFIED;
        }
        return zone.validate(type, name, records);
    }

    private void logValidationResult(final ValidationResult result, final RRCode type,
                                     final String name) {
        switch (result) {
            case VALID:
                logger.debug("DNSSEC validation PASSED: " + type + " " + name);
                break;
            case INVALID:
                logger.warn("DNSSEC validation FAILED: " + type + " " + name);
                break;
            case UNSIGNED:
                logger.debug("Zone unsigned or no RRSIG for: " + type + " " + name);
                break;
            case UNVERIFIED:
                logger.trace("DNSSEC not enabled for query or zone: " + type + " " + name);
                break;
        }
    }

    private boolean shouldRefuseUnsigned(final ValidationResult validation) {
        if (validation != ValidationResult.UNSIGNED) {
            return false;
        }

        final JDNSS.RuntimeConfig config = JDNSS.getRuntimeConfig();
        return config != null && config.isDnssecRefuseUnsigned() && isDnssecEnabled();
    }

    private void addDnssecAuthoritySignature(final RRCode type, final String name) {
        addRRSignature(type, name, authority, ResponseSection.AUTHORITY);
    }

    private void doOneRR(final String name, final RRCode type,
                         final boolean firstRecord, final boolean lastRecord,
                         final RR rr) {
        logger.traceEntry();

        final byte[] add = rr.getBytes(name, minimum);
        appendAnswerRecord(add);

        maybeAddAnswerSignature(lastRecord, rr.getType(), name);

        maybeCreateAuthorities(firstRecord, type, name);
        maybeCreateTypeAdditionals(type, rr, name);
        maybeCreateSoaDnssecAdditionals(type, name);

        logger.traceExit();
    }

    private void maybeAddAnswerSignature(final boolean lastRecord, final RRCode type,
                                         final String name) {
        if (shouldAddAnswerSignature(lastRecord)) {
            addRRSignature(type, name, responses, ResponseSection.ANSWER);
        }
    }

    private boolean shouldAddAnswerSignature(final boolean lastRecord) {
        return lastRecord && isDnssecEnabled();
    }

    private void appendAnswerRecord(final byte[] add) {
        checkAndMarkUdpOverflow(responses.length, add.length);
        responses = Utils.combine(responses, add);
        header.incrementNumAnswers();
    }

    private void maybeCreateAuthorities(final boolean firstTime, final RRCode type,
                                        final String name) {
        if (shouldCreateAuthorities(firstTime, type)) {
            logger.trace("Before calling createAuthorities");
            createAuthorities(name);
            logger.trace("After calling createAuthorities");
        }
    }

    private boolean shouldCreateAuthorities(final boolean firstTime, final RRCode type) {
        return firstTime && type != RRCode.NS && type != RRCode.DNSKEY;
    }

    private void maybeCreateTypeAdditionals(final RRCode type, final RR rr,
                                            final String name) {
        final String additionalHost = getAdditionalHost(type, rr);
        if (additionalHost != null) {
            createAorAAAA(additionalHost, name);
        }
    }

    private String getAdditionalHost(final RRCode type, final RR rr) {
        switch (type) {
            case MX:
                return rr.getHost();
            case NS:
                return rr.getString();
            default:
                return null;
        }
    }

    private void maybeCreateSoaDnssecAdditionals(final RRCode type,
                                                  final String name) {
        if (shouldAddSoaDnssecAdditionals(type)) {
            addSoaDnssecAdditionals(name);
        }
    }

    private boolean shouldAddSoaDnssecAdditionals(final RRCode type) {
        return isDnssecEnabled() && type == RRCode.SOA;
    }

    private void addSoaDnssecAdditionals(final String name) {
        final List<RR> dnsKeyArrayList = zone.get(RRCode.DNSKEY, name);
        createAdditionals(dnsKeyArrayList, name);
    }

    private boolean setZone(@NonNull final String name) {
        zone = JDNSS.getZone(name);
        if (zone.isEmpty()) {
            logger.debug("Zone lookup of " + name + " failed");
            header.markRefused();
            return false;
        }
        return true;
    }

    private boolean setMinimum() {
        String name = zone.getName();
        assert name != null;

        final List<RR> w = zone.get(RRCode.SOA, name);
        if (w.isEmpty()) {
            logger.debug("SOA lookup of " + name + " failed");
            header.markRefused();
            return false;
        }
        SOA = (SOARR) w.get(0);
        minimum = SOA.getMinimum();
        return true;
    }

    private void addAuthorities() {
        addSectionToResponse(authority, numAuthorities, header::setAuthorityCount);
    }

    private void addAdditionals() {
        addSectionToResponse(additional, numAdditionals, header::setAdditionalCount);
    }

    private void addSectionToResponse(final byte[] sectionData, final int sectionCount,
                                      final IntConsumer setHeaderCount) {
        logger.traceEntry();
        logger.trace(sectionCount);

        if (sectionCount <= 0) {
            return;
        }

        if (!canAppendWholeSection(sectionData.length)) {
            header.markTruncated();
            return;
        }

        appendToResponsesAndSetCount(sectionData, sectionCount, setHeaderCount);
    }

    private boolean canAppendWholeSection(final int sectionLength) {
        return !UDP || responses.length + sectionLength < maximumPayload;
    }

    private void appendToResponsesAndSetCount(final byte[] sectionData, final int sectionCount,
                                              final IntConsumer setHeaderCount) {
        responses = Utils.combine(responses, sectionData);
        setHeaderCount.accept(sectionCount);
    }

    /**
     * Given a zone and an MX or NS hostname, see if there is an A or AAAA
     * record we can also send back...
     */
    private void createAorAAAA(@NonNull final String host, @NonNull final String name) {
        logger.traceEntry();

        for (RRCode rrCode: ADDRESS_QUERY_TYPES) {
            createAddressAdditionalsForType(rrCode, host);
        }
    }

    private void createAddressAdditionalsForType(final RRCode rrCode, final String host) {
        final List<RR> records = zone.get(rrCode, host);
        if (!records.isEmpty()) {
            createAdditionals(records, host);
        }
    }

    // put the possible additionals in, but don't add to response until we know there is room for them.
    private void createAdditionals(final List<RR> v, final String host) {
        logger.traceEntry();
        final RRCode type = v.get(0).getType();

        appendAdditionalRecords(v, host);
        maybeAddDnssecAdditionalSignature(type, host);
    }

    private void appendAdditionalRecords(final List<RR> records, final String host) {
        for (RR rr : records) {
            additional = Utils.combine(additional, rr.getBytes(host, minimum));
            numAdditionals++;
        }
    }

    private void maybeAddDnssecAdditionalSignature(final RRCode type, final String host) {
        runIfDnssecEnabled(() -> {
            addRRSignature(type, host, additional, ResponseSection.ADDITIONAL);
        });
    }

    // put the possible authorities in, but don't add to response until we know
    // there is room for them.
    private void createAuthorities(final String name) {
        logger.traceEntry(name);
        final List<RR> nsRecords = zone.get(RRCode.NS, zone.getName());

        appendAuthorityRecordsAndAddressAdditionals(nsRecords, name);
        maybeAddDnssecAuthoritySignature();
    }

    private void appendAuthorityRecordsAndAddressAdditionals(final List<RR> nsRecords,
                                                             final String queryName) {
        for (RR nsrr : nsRecords) {
            authority = Utils.combine(authority, nsrr.getBytes(nsrr.getName(), minimum));
            numAuthorities++;
            createAorAAAA(nsrr.getString(), queryName);
        }
    }

    private void maybeAddDnssecAuthoritySignature() {
        runIfDnssecEnabled(() -> {
            addDnssecAuthoritySignature(RRCode.NS, zone.getName());
        });
    }


    private void addRRSignature(final RRCode type, final String name, final byte[] destination,
                                final ResponseSection section) {
        logger.traceEntry(name);
        final List<RR> rrsigv = zone.get(RRCode.RRSIG, name);
        for (RR foo : rrsigv) {
            final RRSIG rrsig = (RRSIG) foo;
            if (rrsig.getTypeCovered() == type) {
                final byte[] add = rrsig.getBytes(name, minimum);
                appendSignedRecord(section, add, destination);
            }
        }
    }

    private void appendSignedRecord(final ResponseSection section, final byte[] add,
                                    final byte[] destination) {
        final SectionAppendPolicy policy = resolveSectionAppendPolicy(section);
        if (policy == null) {
            logger.error("Shouldn't get here.");
            return;
        }

        appendSignedToSection(add, destination, policy.skipWhenOverflow,
                policy.sectionUpdater, policy.counterIncrementer);
    }

    private SectionAppendPolicy resolveSectionAppendPolicy(final ResponseSection section) {
        switch (section) {
            case ANSWER:
                return resolveAnswerAppendPolicy();
            case AUTHORITY:
                return resolveAuthorityAppendPolicy();
            case ADDITIONAL:
                return resolveAdditionalAppendPolicy();
            default:
                return null;
        }
    }

    private SectionAppendPolicy resolveAnswerAppendPolicy() {
        return new SectionAppendPolicy(true,
                combined -> responses = combined,
                header::incrementNumAnswers);
    }

    private SectionAppendPolicy resolveAuthorityAppendPolicy() {
        return new SectionAppendPolicy(false,
                combined -> authority = combined,
                () -> numAuthorities++);
    }

    private SectionAppendPolicy resolveAdditionalAppendPolicy() {
        return new SectionAppendPolicy(true,
                combined -> additional = combined,
                () -> numAdditionals++);
    }

    private void appendSignedToSection(final byte[] add, final byte[] destination,
                                       final boolean skipWhenOverflow,
                                       final Consumer<byte[]> sectionUpdater,
                                       final Runnable counterIncrementer) {
        if (shouldSkipSignedSection(add.length, skipWhenOverflow)) {
            return;
        }

        sectionUpdater.accept(Utils.combine(destination, add));
        counterIncrementer.run();
    }

    private boolean shouldSkipSignedSection(final int additionalLength,
                                            final boolean skipWhenOverflow) {
        final boolean overflow = checkAndMarkUdpOverflow(responses.length, additionalLength);
        return overflow && skipWhenOverflow;
    }

    private boolean checkAndMarkUdpOverflow(final int currentLength, final int additionalLength) {
        if (!UDP) {
            return false;
        }

        if (currentLength + additionalLength > maximumPayload) {
            header.markTruncated();
            return true;
        }

        return false;
    }

    private void addNSECRecords(final String name) {
        logger.traceEntry();
        final List<RR> nsecv = zone.get(RRCode.NSEC, zone.getName());

        final NSECRR nsec = (NSECRR) nsecv.get(0);
        final byte[] add = nsec.getBytes(name, minimum);
        authority = Utils.combine(authority, add);
        numAuthorities++;
    }

    private Map.Entry<String, List<RR>> findRR(final RRCode type, final String name) {
        logger.traceEntry();
        final List<RR> list = zone.get(type, name);
        if (list.isEmpty()) {
            logger.debug("Didn't find: " + name);
            return handleMissingRecordLookup(type, name);
        }

        Map.Entry<java.lang.String, List<edu.msudenver.cs.jdnss.RR>> ret =
                Map.entry(name, list);
        logger.traceExit(ret);
        return ret;
    }

    private Map.Entry<String, List<RR>> handleMissingRecordLookup(final RRCode type,
                                                                  final String name) {
        if (isAddressQueryType(type)) {
            return lookForCNAME(type, name);
        }

        handleMissingRecord(type, name);
        return emptyResult();
    }

    private Map.Entry<String, List<RR>> emptyResult() {
        return EMPTY_RESULT;
    }

    private boolean isAddressQueryType(final RRCode type) {
        return ADDRESS_QUERY_TYPES.contains(type);
    }

    private Map.Entry<String, List<RR>> lookForCNAME(final RRCode type, final String name) {
        logger.traceEntry();
        logger.debug("Looking for a CNAME for " + name);

        final List<RR> u = zone.get(RRCode.CNAME, name);
        if (u.isEmpty()) {
            handleMissingRecord(type, name);
            return emptyResult();
        }

        return resolveCnameTarget(type, name, u);
    }

    private Map.Entry<String, List<RR>> resolveCnameTarget(final RRCode type,
                                                           final String name,
                                                           final List<RR> cnameRecords) {
        final String targetName = cnameRecords.get(0).getString();
        final List<RR> targetRecords = zone.get(type, targetName);
        if (!targetRecords.isEmpty()) {
            appendCnameRecord(name, cnameRecords);
            return Map.entry(targetName, targetRecords);
        }

        return emptyResult();
    }

    private void appendCnameRecord(final String name, final List<RR> cnameRecords) {
        responses = Utils.combine(responses, cnameRecords.get(0).getBytes(name, minimum));
        header.incrementNumAnswers();
    }

    /*
    Suppose that an authoritative server has an A RR but has no AAAA RR for a
    host name.  Then, the server should return a response to a query for an
    AAAA RR of the name with the response code(RCODE) being 0(indicating no
    error) and with an empty answer section(see Sections 4.3.2 and 6.2.4 of
    [1]).  Such a response indicates that there is at least one RR of a
    different type than AAAA for the queried name, and the stub resolver can
    then look for A RRs.

    This way, the caching server can cache the fact that the queried name has
    no AAAA RR(but may have other types of RRs), and thus improve the response
    time to further queries for an AAAA RR of the name.
    */
    private void handleMissingRecord(final RRCode type, final String name) {
        logger.traceEntry();
        if (nameHasAnyRecords(name)) {
            header.markNoError();
            maybeAddNsecRecord(name);
            return;
        }

        markNameError(type, name);
    }

    private boolean nameHasAnyRecords(final String name) {
        for (RRCode rrCode : DATA_RR_TYPES) {
            if (!zone.get(rrCode, name).isEmpty()) {
                return true;
            }
        }
        return false;
    }

    private void maybeAddNsecRecord(final String name) {
        runIfDnssecEnabled(() -> {
            addNSECRecords(name);
        });
    }

    private void runIfDnssecEnabled(final Runnable action) {
        if (isDnssecEnabled()) {
            action.run();
        }
    }

    private void markNameError(final RRCode type, final String name) {
        logger.debug(type.toString() + " lookup of " + name + " failed");
        header.markNameError();
    }


    byte[] getBytes() {
        logger.traceEntry();
        final byte[] whole = appendOptRecordIfPresent(buildResponseBytes(responses));
        if (!UDP || whole.length <= maximumPayload) {
            return whole;
        }

        /*
        RFC 6891 section 7 and RFC 2181 section 9: never send more over UDP
        than the client said it can take.  The checks made while adding
        records don't catch everything (the answer section isn't checked),
        so this last check makes sure: send just the question, with TC set,
        and the client asks again over TCP.
        */
        logger.debug("Reply of {} bytes is over the client's {}: truncating",
                whole.length, maximumPayload);
        header.markTruncatedToQuestionOnly();
        finalizeHeader();
        return appendOptRecordIfPresent(buildResponseBytes(new byte[0]));
    }

    private byte[] buildResponseBytes(final byte[] records) {
        byte[] responseBytes = new byte[0];
        responseBytes = Utils.combine(responseBytes, header.getHeader());
        responseBytes = Utils.combine(responseBytes, query.buildResponseQueries());
        responseBytes = Utils.combine(responseBytes, records);
        return responseBytes;
    }

    private byte[] appendOptRecordIfPresent(final byte[] responseBytes) {
        /*
        If an OPT record is present in a received request, compliant
        responders MUST include an OPT record in their respective responses.
         */
        if (optRecord != null) {
            return Utils.combine(responseBytes, optRecord.getBytes());
        }

        return responseBytes;
    }

}
