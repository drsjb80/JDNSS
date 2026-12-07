package edu.msudenver.cs.jdnss;

import org.apache.logging.log4j.Logger;

import java.util.*;

enum ResponseSection {
    ANSWER, ADDITIONAL, AUTHORITY
}

class Response {
    private final Logger logger = JDNSS.logger;
    private static final Set<RRCode> ADDRESS_QUERY_TYPES = EnumSet.of(RRCode.A, RRCode.AAAA);
    private static final Map.Entry<String, List<RR>> EMPTY_RESULT =
            Map.entry("", Collections.emptyList());

    private static final byte[] NO_RECORDS = new byte[0];

    /*
    The three sections are kept apart while records are added, and only
    put together in buildReply, which is also the one place the reply's
    size is checked.  (The answer count lives in the header.)
    */
    // Each change to the reply's header makes a new one; see Header.
    private Header header;
    private byte[] answers = NO_RECORDS;
    private int numAnswers;
    private byte[] authority = NO_RECORDS;
    private int numAuthorities;
    private byte[] additional = NO_RECORDS;
    private int numAdditionals;
    private Zone zone;
    private int minimum;
    private boolean DNSSEC = false;
    // What every client can take over UDP, with or without EDNS.
    private static final int MINIMUM_UDP_PAYLOAD = 512;
    private int maximumPayload = MINIMUM_UDP_PAYLOAD;
    private SOARR SOA;
    private final boolean UDP;
    private final Query query;
    private final OPTRR optRecord;
    private final boolean reportBadVersion;
    private final byte[] reply;

    // Enough for any real chain of CNAMEs, and a stop for a loop of them.
    private static final int MAX_CNAME_CHAIN = 8;
    // Set when the CNAMEs already in the answer are all there is to say,
    // because the chain leaves the zone (or loops): a negative answer, with
    // its SOA, would be about a name that isn't ours.
    private boolean answerIsComplete = false;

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
        this.header = Header.replyTo(query.getHeader(), query.getQueries().length);
        this.UDP = UDP;

        /*
        Query marks its header FORMERR or NOTIMP when it can't treat the
        request as an ordinary query (for example, a COOKIE option of an
        impossible length, or a NOTIFY).  That error is the whole answer: no
        records.  If the request had an OPT record we could read, the reply
        has one too (RFC 6891 section 7), but it reports only that error,
        not BADVERS as well.
        */
        final int requestError = query.getHeader().rcode();
        final boolean rejected = ErrorCodes.NOERROR.code != requestError;
        this.optRecord = query.getOptrr();
        this.reportBadVersion = !rejected;

        if (ErrorCodes.NOTIMPL.code == requestError) {
            header = header.withRcode(ErrorCodes.NOTIMPL);
        } else if (rejected) {
            header = header.withRcode(ErrorCodes.FORMERROR);
        } else if (optRecord != null && optRecord.isBadVersion()) {
            // BADVERS: no records; our OPT record carries the error code.
            logger.debug("Answering BADVERS to an EDNS version we don't support");
        } else if (0 == query.getQueries().length) {
            // Query let this through only as a request for a server cookie
            // (RFC 7873 section 5.4): nothing to answer, and our OPT record
            // carries the cookie.
            logger.debug("Answering a query for a server cookie alone");
        } else if (isZoneTransfer(query.getQueries()[0])) {
            // JDNSS leaves zone transfers out on purpose.  A plain REFUSED
            // says so; answering the question normally would send a lone
            // SOA, which looks like a transfer that starts and never ends.
            header = header.withRcode(ErrorCodes.REFUSED).notAuthoritative();
        } else {
            // Query has checked that there is exactly one question here.
            processQuery(query.getQueries()[0]);
        }

        reply = buildReply();
    }

    private static final int TYPE_ANY = 255;
    private static final int TYPE_IXFR = 251;
    private static final int TYPE_AXFR = 252;

    private static boolean isZoneTransfer(final Question question) {
        final int type = question.typeCode();
        return TYPE_AXFR == type || TYPE_IXFR == type;
    }

    private void processQuery(final Question q) {
        final String name = q.name();
        final RRCode type = q.type();

        if (!prepareQueryContext(name)) {
            return;
        }

        final String cut = findZoneCut(name);
        if (cut != null && !(RRCode.DS == type && cut.equalsIgnoreCase(name))) {
            refer(cut);
            return;
        }

        if (TYPE_ANY == q.typeCode()) {
            answerAny(name);
            return;
        }

        if (!q.isKnownType()) {
            answerUnknownType(q.typeCode(), name);
            return;
        }

        final ResolvedRecords resolvedRecords = resolveRecords(type, name);
        processResolvedRecords(resolvedRecords.name, type, resolvedRecords.records);
    }

    /*
    RFC 8482: a question of type ANY asks for every record at a name, and
    is mostly used to get a large reply sent at someone else.  The answer
    is one small, made-up HINFO record instead, whose "RFC8482" says why.
    A name that doesn't exist is still "no such name".
    */
    private void answerAny(final String name) {
        if (!zone.exists(name)) {
            noResourceRecord(name);
            header = header.withRcode(ErrorCodes.NAMEERROR);
            return;
        }
        final HINFORR hinfo = new HINFORR(name, SOA.ttl(), "RFC8482", "");
        appendAnswerRecord(hinfo.getBytes(name, minimum));
    }

    /*
    RFC 1034 section 4.3.2, step 3b: NS records below the zone's own name
    hand that part of the tree to other servers (a "delegation"), and the
    place they start is a "zone cut".  Returns the cut at or above the name,
    or null if the name is ours to answer for.
    */
    private String findZoneCut(final String name) {
        String candidate = name;
        while (isInZone(candidate) && !candidate.equalsIgnoreCase(zone.getName())) {
            if (!zone.get(RRCode.NS, candidate).isEmpty()) {
                return candidate;
            }
            candidate = candidate.substring(candidate.indexOf('.') + 1);
        }
        return null;
    }

    /*
    A referral: no answer, and the child zone's servers in the authority
    section, with their addresses ("glue") if we have them.  It isn't
    authoritative, since the child zone's servers are the authority.  (The
    DS record at a cut belongs to the parent zone, so a question for it is
    answered, not referred.)
    */
    private void refer(final String cut) {
        logger.debug("Referring a question at or below " + cut);
        header = header.notAuthoritative();
        for (RR nameServer : zone.get(RRCode.NS, cut)) {
            authority = Utils.combine(authority, nameServer.getBytes(cut, minimum));
            numAuthorities++;
            createAorAAAA(nameServer.pointsTo(), cut);
        }
        if (isDnssecEnabled()) {
            addDelegationSigner(cut);
        }
    }

    /*
    RFC 4035 section 3.1.4: a referral says whether the child zone is
    signed.  If it is, the parent has its DS records, which go along with
    their signatures; a resolver trusts the child's keys through them.  If
    not, the proof that the cut has no DS: its NSEC, or NSEC3 (RFC 5155
    section 7.2.7).  (The NS records aren't signed: they belong to the child.)
    */
    private void addDelegationSigner(final String cut) {
        final List<RR> signers = zone.get(RRCode.DS, cut);
        if (!signers.isEmpty()) {
            for (RR ds : signers) {
                appendToSection(ResponseSection.AUTHORITY, ds.getBytes(cut, minimum));
            }
            addRRSignature(RRCode.DS, cut, ResponseSection.AUTHORITY);
            return;
        }
        addProof(noDataProof(cut));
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
            if (!answerIsComplete) {
                // The key is the name the "no" is about: the end of any CNAMEs.
                noResourceRecord(resolved.getKey());
            }
            return new ResolvedRecords(name, Collections.emptyList());
        }

        return new ResolvedRecords(resolved.getKey(), resolved.getValue());
    }

    private void processResolvedRecords(final String name, final RRCode type,
                                        final List<RR> records) {
        final ValidationResult validation = validateIfDnssecEnabled(type, name, records);
        logValidationResult(validation, type, name);

        if (shouldRefuseUnsigned(validation, records)) {
            header = header.withRcode(ErrorCodes.SERVFAIL);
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
            DNSSEC = optRecord.dnssecOk();
            // RFC 6891 section 6.2.3: a size below 512 is treated as 512.
            // And no more than our own size, 1232 (DNS Flag Day 2020): a
            // bigger UDP reply is split into IP fragments, which firewalls
            // often drop and attackers can forge.  TCP has no such limit.
            maximumPayload = Math.min(OPTRR.OUR_UDP_PAYLOAD,
                    Math.max(MINIMUM_UDP_PAYLOAD, optRecord.payloadSize()));
        }
    }

    /*
    RFC 3597: we can't hold records of a type we don't recognize, so the
    answer is "no data" for a name that exists, or NXDOMAIN if it doesn't.
    Either way the SOA goes in the authority section, as for any other
    negative answer.
    */
    private void answerUnknownType(final int typeCode, final String name) {
        logger.debug("No records of unrecognized type " + typeCode + " for " + name);
        noResourceRecord(name);
        if (!nameHasAnyRecords(name)) {
            header = header.withRcode(ErrorCodes.NAMEERROR);
        }
    }

    /**
     * A "no": the zone's SOA, so the answer can be cached (RFC 2308), and,
     * when DNSSEC records were asked for, the SOA's signatures and the NSEC
     * records that prove the "no", each with its own signatures.
     */
    private void noResourceRecord(final String deniedName) {
        logger.traceEntry();
        authority = Utils.combine(authority, SOA.getNegativeAnswerBytes(zone.getName()));
        numAuthorities = 1;
        if (isDnssecEnabled()) {
            addNegativeSoaSignatures();
            addDenialProof(deniedName);
        }
        logger.traceExit();
    }

    /** Signed with the SOA's own TTL, which a "no" lowers to its negative TTL. */
    private void addNegativeSoaSignatures() {
        final String apex = zone.getName();
        for (RR rr : zone.get(RRCode.RRSIG, apex)) {
            if (((RRSIG) rr).typeCovered() == RRCode.SOA) {
                appendToSection(ResponseSection.AUTHORITY,
                        rr.getBytesWithTtl(apex, SOA.getNegativeTtl()));
            }
        }
    }

    private void addDenialProof(final String deniedName) {
        addProof(zone.exists(deniedName) ? noDataProof(deniedName) : noSuchNameProof(deniedName));
    }

    /** A zone is signed with NSEC (RFC 4035) or NSEC3 (RFC 5155); the proofs differ. */
    private List<? extends RR> noDataProof(final String name) {
        return Nsec3Proof.isUsedBy(zone)
                ? Nsec3Proof.forNoData(zone, name)
                : NsecProof.forNoData(zone, name);
    }

    private List<? extends RR> noSuchNameProof(final String name) {
        return Nsec3Proof.isUsedBy(zone)
                ? Nsec3Proof.forNoSuchName(zone, name)
                : NsecProof.forNoSuchName(zone, name);
    }

    /** Each NSEC or NSEC3 record, with its signatures. */
    private void addProof(final List<? extends RR> proof) {
        for (RR record : proof) {
            appendToSection(ResponseSection.AUTHORITY, record.getBytes(record.name(), minimum));
            addRRSignature(record.type(), record.name(), ResponseSection.AUTHORITY);
        }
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

    private boolean shouldRefuseUnsigned(final ValidationResult validation,
                                         final List<RR> records) {
        // A "no" has no records to sign; its SOA and proof carry their own
        // signatures.
        if (records.isEmpty() || validation != ValidationResult.UNSIGNED) {
            return false;
        }

        final JDNSS.RuntimeConfig config = JDNSS.getRuntimeConfig();
        return config != null && config.isDnssecRefuseUnsigned() && isDnssecEnabled();
    }

    private void addDnssecAuthoritySignature(final RRCode type, final String name) {
        addRRSignature(type, name, ResponseSection.AUTHORITY);
    }

    private void doOneRR(final String name, final RRCode type,
                         final boolean firstRecord, final boolean lastRecord,
                         final RR rr) {
        logger.traceEntry();

        final byte[] add = rr.getBytes(name, minimum);
        appendAnswerRecord(add);

        maybeAddAnswerSignature(lastRecord, rr.type(), name);

        maybeCreateAuthorities(firstRecord, type, name);
        maybeCreateTypeAdditionals(type, rr, name);
        maybeCreateSoaDnssecAdditionals(type, name);

        logger.traceExit();
    }

    private void maybeAddAnswerSignature(final boolean lastRecord, final RRCode type,
                                         final String name) {
        if (shouldAddAnswerSignature(lastRecord)) {
            addRRSignature(type, name, ResponseSection.ANSWER);
        }
    }

    private boolean shouldAddAnswerSignature(final boolean lastRecord) {
        return lastRecord && isDnssecEnabled();
    }

    private void appendAnswerRecord(final byte[] add) {
        answers = Utils.combine(answers, add);
        numAnswers++;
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
            case SRV:
            case NS:
                return rr.pointsTo();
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

    private boolean setZone(final String name) {
        zone = JDNSS.getZone(name);
        if (zone.isEmpty()) {
            logger.debug("Zone lookup of " + name + " failed");
            header = header.withRcode(ErrorCodes.REFUSED).notAuthoritative();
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
            header = header.withRcode(ErrorCodes.REFUSED).notAuthoritative();
            return false;
        }
        SOA = (SOARR) w.get(0);
        minimum = SOA.minimum();
        return true;
    }

    /**
     * Given a zone and an MX or NS hostname, see if there is an A or AAAA
     * record we can also send back...
     */
    private void createAorAAAA(final String host, final String name) {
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
        final RRCode type = v.get(0).type();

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
            addRRSignature(type, host, ResponseSection.ADDITIONAL);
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
            authority = Utils.combine(authority, nsrr.getBytes(nsrr.name(), minimum));
            numAuthorities++;
            createAorAAAA(nsrr.pointsTo(), queryName);
        }
    }

    private void maybeAddDnssecAuthoritySignature() {
        runIfDnssecEnabled(() -> {
            addDnssecAuthoritySignature(RRCode.NS, zone.getName());
        });
    }


    /**
     * Add every signature over one RRset.  There may be several: a DNSKEY
     * RRset is signed by each key-signing key and each zone-signing key.
     */
    private void addRRSignature(final RRCode type, final String name,
                                final ResponseSection section) {
        logger.traceEntry(name);
        for (RR rr : zone.get(RRCode.RRSIG, name)) {
            final RRSIG rrsig = (RRSIG) rr;
            if (rrsig.typeCovered() == type) {
                appendToSection(section, rrsig.getBytes(name, minimum));
            }
        }
    }

    private void appendToSection(final ResponseSection section, final byte[] record) {
        switch (section) {
            case ANSWER:
                answers = Utils.combine(answers, record);
                numAnswers++;
                break;
            case AUTHORITY:
                authority = Utils.combine(authority, record);
                numAuthorities++;
                break;
            case ADDITIONAL:
                additional = Utils.combine(additional, record);
                numAdditionals++;
                break;
        }
    }

    private Map.Entry<String, List<RR>> findRR(final RRCode type, final String name) {
        logger.traceEntry();
        // RFC 5155 section 7.2.8: NSEC3 records aren't data at any name.  A
        // question for one is answered as for a type the name doesn't have,
        // or, at a hashed name, as for a name that doesn't exist.
        final List<RR> list = RRCode.NSEC3 == type
                ? Collections.emptyList()
                : zone.get(type, name);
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
        if (RRCode.CNAME != type) {
            return followCNAMEs(type, name);
        }

        handleMissingRecord(type, name);
        return Map.entry(name, Collections.emptyList());
    }

    private Map.Entry<String, List<RR>> emptyResult() {
        return EMPTY_RESULT;
    }

    /*
    RFC 1034 section 4.3.2, step 3a: a name with a CNAME has no other data,
    so the answer is the CNAME followed by the answer for the name it points
    to, which may have a CNAME of its own.  The chain stops at the edge of
    the zone: the resolver asks the right servers about names outside it.
    It also stops after a few links, so a loop of CNAMEs can't go on forever.
    */
    private Map.Entry<String, List<RR>> followCNAMEs(final RRCode type, final String name) {
        String current = name;

        for (int link = 0; link < MAX_CNAME_CHAIN; link++) {
            final List<RR> cnames = zone.get(RRCode.CNAME, current);
            if (cnames.isEmpty()) {
                // RFC 6604: "no such name" is about the end of the chain.
                handleMissingRecord(type, current);
                return Map.entry(current, Collections.emptyList());
            }

            appendCnameRecord(current, cnames);
            current = cnames.get(0).pointsTo();

            if (!isInZone(current)) {
                answerIsComplete = true;
                return emptyResult();
            }

            final List<RR> records = zone.get(type, current);
            if (!records.isEmpty()) {
                return Map.entry(current, records);
            }
        }

        logger.warn("Stopped following CNAMEs from " + name + ": too many, or a loop");
        answerIsComplete = true;
        return emptyResult();
    }

    /** Whether a name is this zone's own name or below it. */
    private boolean isInZone(final String name) {
        final String lowerName = name.toLowerCase(Locale.ROOT);
        final String apex = zone.getName().toLowerCase(Locale.ROOT);
        return lowerName.equals(apex) || lowerName.endsWith("." + apex);
    }

    private void appendCnameRecord(final String name, final List<RR> cnameRecords) {
        answers = Utils.combine(answers, cnameRecords.get(0).getBytes(name, minimum));
        numAnswers++;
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
            header = header.withRcode(ErrorCodes.NOERROR);
            return;
        }

        markNameError(type, name);
    }

    private boolean nameHasAnyRecords(final String name) {
        return zone.exists(name);
    }

    private void runIfDnssecEnabled(final Runnable action) {
        if (isDnssecEnabled()) {
            action.run();
        }
    }

    private void markNameError(final RRCode type, final String name) {
        logger.debug(type.toString() + " lookup of " + name + " failed");
        header = header.withRcode(ErrorCodes.NAMEERROR);
    }


    byte[] getBytes() {
        return reply.clone();
    }

    /*
    Put the reply together.  Over UDP it must not be bigger than the client
    said it can take (RFC 6891 section 7), so, while it's too big:

    1. Leave out the additional section.  Those records are extra help
       (such as a mail server's addresses), not what was asked for, so the
       reply isn't marked truncated (RFC 2181 section 9).
    2. Send only the question, with TC set, so the client asks again over
       TCP.

    Our OPT record is always kept.  This is the only place the size is
    checked.
    */
    private byte[] buildReply() {
        final byte[] whole = assemble(answers, numAnswers, authority, numAuthorities,
                additional, numAdditionals);
        if (fits(whole)) {
            return whole;
        }

        logger.debug("Reply of {} bytes is over the client's {}: leaving out additional records",
                whole.length, maximumPayload);
        final byte[] withoutAdditional = assemble(answers, numAnswers, authority, numAuthorities,
                NO_RECORDS, 0);
        if (fits(withoutAdditional)) {
            return withoutAdditional;
        }

        logger.debug("Still too big: sending only the question, truncated");
        header = header.truncatedToQuestionOnly();
        return assemble(NO_RECORDS, 0, NO_RECORDS, 0, NO_RECORDS, 0);
    }

    private boolean fits(final byte[] candidate) {
        return !UDP || candidate.length <= maximumPayload;
    }

    /** The wire bytes of a reply with these sections, under a header that counts them. */
    private byte[] assemble(final byte[] answerSection, final int answerCount,
                            final byte[] authoritySection, final int authorityCount,
                            final byte[] additionalSection, final int additionalCount) {
        // Our OPT record goes at the end of the additional section.
        final Header counted = header.withCounts(answerCount, authorityCount,
                additionalCount + (optRecord == null ? 0 : 1));

        byte[] responseBytes = counted.toBytes();
        responseBytes = Utils.combine(responseBytes, query.buildResponseQueries());
        responseBytes = Utils.combine(responseBytes, answerSection);
        responseBytes = Utils.combine(responseBytes, authoritySection);
        responseBytes = Utils.combine(responseBytes, additionalSection);
        return appendOptRecordIfPresent(responseBytes);
    }

    private byte[] appendOptRecordIfPresent(final byte[] responseBytes) {
        /*
        If an OPT record is present in a received request, compliant
        responders MUST include an OPT record in their respective responses.
         */
        if (optRecord != null) {
            return Utils.combine(responseBytes, optRecord.getBytes(reportBadVersion));
        }

        return responseBytes;
    }

}
