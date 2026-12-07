package edu.msudenver.cs.jdnss;

import org.apache.logging.log4j.Logger;
import org.apache.logging.log4j.message.ObjectMessage;

import java.io.*;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Pattern;

// IPV6 addresses: http://www.faqs.org/rfcs/rfc1884.html
// IPV6 DNS: http://www.faqs.org/rfcs/rfc1886.html

class Parser {
    private static final class RecordProgress {
        private final RRCode token;
        private final boolean done;

        private RecordProgress(final RRCode token, final boolean done) {
            this.token = token;
            this.done = done;
        }
    }

    private static final int NOTOK = -1;

    private static final Set<RRCode> RR_TOKENS = EnumSet.of(
            RRCode.A,
            RRCode.NS,
            RRCode.CNAME,
            RRCode.SOA,
            RRCode.PTR,
            RRCode.HINFO,
            RRCode.MX,
            RRCode.TXT,
            RRCode.AAAA,
            RRCode.A6,
            RRCode.DNAME,
            RRCode.DS,
            RRCode.SRV,
            RRCode.RRSIG,
            RRCode.NSEC,
            RRCode.DNSKEY,
            RRCode.INCLUDE,
            RRCode.ORIGIN,
            RRCode.TTL,
            RRCode.NSEC3,
            RRCode.NSEC3PARAM,
            RRCode.TLSA,
            RRCode.CAA);

    private static final Pattern IPV4_PATTERN = Pattern.compile("(\\d+\\.){3}+\\d+");
    private static final Pattern IPV6_PATTERN = Pattern.compile("(\\p{XDigit}*:)+\\p{XDigit}*");
    private static final Pattern IPV6_MIXED_PATTERN = Pattern.compile("(\\p{XDigit}*:)+(\\d+\\.){3}+\\d+");
    private static final Pattern INADDR_ARPA_V4_PATTERN = Pattern.compile("(\\d+\\.){4}+in-addr\\.arpa\\.");
    private static final Pattern INADDR_ARPA_V6_PATTERN = Pattern.compile("(\\d+\\.){32}+in-addr\\.arpa\\.");
    private static final Pattern IP6_INT_V6_PATTERN = Pattern.compile("(\\d+\\.){32}+ip6\\.int\\.");
    private static final Pattern DATE_PATTERN = Pattern.compile("\\d{14}");
    private static final Pattern INTEGER_PATTERN = Pattern.compile("\\d+");
    private static final Pattern MDWH_PATTERN = Pattern.compile("\\d+[MHDW]");
    private static final Pattern HEX_PATTERN = Pattern.compile("[0-9A-Fa-f]+");
    private static final Pattern FQDN_PATTERN = Pattern.compile("([-a-zA-Z0-9_]+\\.)+");
    private static final Pattern PQDN_PATTERN = Pattern.compile("[-a-zA-Z0-9_]+(\\.[-a-zA-Z0-9_]+)*");
    // One piece of base64: keys and signatures are broken into pieces at any
    // point, so only the pieces joined together must be whole base64.
    private static final Pattern BASE64_PATTERN = Pattern.compile("[A-Za-z0-9+/]+={0,2}");

    static final int MAX_INCLUDE_DEPTH = 32;

    private static final int DAYSINWEEK = 7;
    private static final int HOURSINDAY = 24;
    private static final int MINUTESINHOUR = 60;
    private static final int SECONDSINMINUTE = 60;

    private int intValue;
    private String origin;
    private String stringValue;

    private String currentName;
    private int SOATTL = -1;
    private int SOAMinimumTTL = -1;
    private int globalTTL = -1;
    private int currentTTL = -1;

    private StreamTokenizer st;
    private final Map<String, RRCode> tokens = new Hashtable<>();
    private final Deque<String> includeStack = new ArrayDeque<>();

    private final BindZone zone;
    private ParsingContext context;
    private final Logger logger = JDNSS.logger;
    private boolean inBase64;
    private File includeDirectory;
    // False for forOneRecord: text from outside the zone files may not
    // run directives, since $INCLUDE reads a file.
    private final boolean directivesAllowed;
    // Something couldn't be read; failures are logged and skipped, so a
    // caller reading one record checks this to drop the whole line.
    private boolean failed;

    /**
     * The main parsing routine.
     *
     * @param in where the information is coming from
     */
    Parser(final InputStream in, final BindZone zone) throws UnsupportedEncodingException {
        this(in, zone, null);
    }

    Parser(final InputStream in, final BindZone zone, final File includeDirectory)
            throws UnsupportedEncodingException {
        this(in, zone, includeDirectory, true);
    }

    /**
     * A parser for one record written as a line of a zone file, such as a
     * zone database row: "www.example.com. 3600 IN A 192.0.2.1".  Every
     * directive ($INCLUDE, $ORIGIN, $TTL) is refused, so the text can't make
     * JDNSS read a file.  The zone should have the root ("") as its name, so
     * that names in the data need no trailing dot.
     */
    static Parser forOneRecord(final String line, final BindZone zone)
            throws UnsupportedEncodingException {
        return new Parser(new ByteArrayInputStream(line.getBytes(StandardCharsets.UTF_8)),
                zone, null, false);
    }

    private Parser(final InputStream in, final BindZone zone, final File includeDirectory,
                   final boolean directivesAllowed) throws UnsupportedEncodingException {
        this.zone = zone;
        this.includeDirectory = includeDirectory;
        this.directivesAllowed = directivesAllowed;
        this.context = new ParsingContext(zone.getName(), zone);

        /*
        ** set up the tokenizer
        */
        st = new StreamTokenizer(new InputStreamReader(in, "UTF-8"));

        initTokenizer(st);

        registerTokens();

        origin = zone.getName();
    }

    private void registerTokens() {
        tokens.put("SOA", RRCode.SOA);
        tokens.put("IN", RRCode.IN);
        tokens.put("MX", RRCode.MX);
        tokens.put("NS", RRCode.NS);
        tokens.put("A", RRCode.A);
        tokens.put("AAAA", RRCode.AAAA);
        tokens.put("A6", RRCode.A6);
        tokens.put("CNAME", RRCode.CNAME);
        tokens.put("PTR", RRCode.PTR);
        tokens.put("TXT", RRCode.TXT);
        tokens.put("HINFO", RRCode.HINFO);
        tokens.put("SRV", RRCode.SRV);
        tokens.put("RRSIG", RRCode.RRSIG);
        tokens.put("NSEC", RRCode.NSEC);
        tokens.put("DNSKEY", RRCode.DNSKEY);
        tokens.put("NSEC3", RRCode.NSEC3);
        tokens.put("NSEC3PARAM", RRCode.NSEC3PARAM);
        tokens.put("TLSA", RRCode.TLSA);
        tokens.put("CAA", RRCode.CAA);
        tokens.put("DS", RRCode.DS);
        tokens.put("$INCLUDE", RRCode.INCLUDE);
        tokens.put("$ORIGIN", RRCode.ORIGIN);
        tokens.put("$TTL", RRCode.TTL);
    }

    private void initTokenizer(final StreamTokenizer st) {
        st.commentChar(';');

        /*
        ** putting 0-9 into wordChars doesn't work unless one
        ** first makes them ordinary.  weird.  It's because StreamTokenizer
        ** reads numbers by default, and digits and '.' stay part of a
        ** number until made ordinary: a lone "." (the root, as in
        ** "MX 0 .") was read as the number 0.
        */
        st.ordinaryChars('0', '9');
        st.wordChars('0', '9');
        st.ordinaryChar('.');
        st.wordChars('.', '.');
        st.wordChars(':', ':');
        st.wordChars('$', '$');
        st.wordChars('\\', '\\');
        st.wordChars('[', '[');
        st.wordChars(']', ']');
        st.wordChars('/', '/');
        st.wordChars('+', '+');
        st.wordChars('=', '=');
        st.wordChars('_', '_');

        st.quoteChar('"');

        st.slashSlashComments(true);
        st.slashStarComments(true);
    }

    private RRCode matcher(final String a) {
        logger.traceEntry(new ObjectMessage(a));

        RRCode token = matchIpv4Token(a);
        if (token != null) return token;

        token = matchIpv6Token(a);
        if (token != null) return token;

        token = matchInAddrToken(a);
        if (token != null) return token;

        token = matchDateToken(a);
        if (token != null) return token;

        token = matchIntegerToken(a);
        if (token != null) return token;

        token = matchMdwhToken(a);
        if (token != null) return token;

        token = matchHexToken(a);
        if (token != null) return token;

        token = matchFqdnToken(a);
        if (token != null) return token;

        token = matchPqdnToken(a);
        if (token != null) return token;

        token = matchBase64Token(a);
        if (token != null) return token;

        logger.fatal("Unknown token on line " + st.lineno() + ": " + a);
        return RRCode.NOTOK;
    }

    private RRCode matchIpv4Token(final String tokenText) {
        if (IPV4_PATTERN.matcher(tokenText).matches()) {
            stringValue = tokenText;
            logger.traceExit("IPV4ADDR");
            return RRCode.IPV4ADDR;
        }
        return null;
    }

    private RRCode matchIpv6Token(final String tokenText) {
        if (IPV6_PATTERN.matcher(tokenText).matches()
                || IPV6_MIXED_PATTERN.matcher(tokenText).matches()) {
            // Kept as written: Utils.IPV6 reads every form, and squeezing
            // out zero groups here once turned 2001:db8:0:1::5 into
            // 2001:db8::1::5.
            stringValue = tokenText;
            logger.trace(stringValue);
            logger.traceExit("IPV6ADDR");
            return RRCode.IPV6ADDR;
        }
        return null;
    }

    private RRCode matchInAddrToken(final String tokenText) {
        final String lower = tokenText.toLowerCase();
        if (INADDR_ARPA_V4_PATTERN.matcher(lower).matches()
                || INADDR_ARPA_V6_PATTERN.matcher(lower).matches()
                || IP6_INT_V6_PATTERN.matcher(lower).matches()) {
            stringValue = lower.replaceFirst("\\.$", "");
            logger.trace(stringValue);
            logger.traceExit("INADDR");
            return RRCode.INADDR;
        }
        return null;
    }

    private RRCode matchDateToken(final String tokenText) {
        if (DATE_PATTERN.matcher(tokenText).matches()) {
            calculateDate(tokenText);
            logger.traceExit("DATE");
            return RRCode.DATE;
        }
        return null;
    }

    private RRCode matchIntegerToken(final String tokenText) {
        if (INTEGER_PATTERN.matcher(tokenText).matches()) {
            intValue = Integer.parseInt(tokenText);
            logger.trace(intValue);
            logger.traceExit("INT");
            return RRCode.INT;
        }
        return null;
    }

    private RRCode matchMdwhToken(final String tokenText) {
        if (MDWH_PATTERN.matcher(tokenText).matches()) {
            calculateMDWM(tokenText);
            logger.trace(intValue);
            logger.traceExit("INT");
            return RRCode.INT;
        }
        return null;
    }

    private RRCode matchHexToken(final String tokenText) {
        if (HEX_PATTERN.matcher(tokenText).matches()) {
            stringValue = tokenText;
            return RRCode.HEX;
        }
        return null;
    }

    private RRCode matchFqdnToken(final String tokenText) {
        // A lone dot is the root, the end of every name.  It's kept as "."
        // since taking off the final dot, as below, would leave nothing.
        if (".".equals(tokenText)) {
            stringValue = ".";
            logger.traceExit("DN");
            return RRCode.DN;
        }
        if (FQDN_PATTERN.matcher(tokenText).matches()) {
            stringValue = tokenText.replaceFirst("\\.$", "");
            logger.trace(stringValue);
            logger.traceExit("DN");
            return RRCode.DN;
        }
        return null;
    }

    private RRCode matchPqdnToken(final String tokenText) {
        if (!inBase64 && PQDN_PATTERN.matcher(tokenText).matches()) {
            stringValue = relativeName(tokenText);
            logger.trace(stringValue);
            logger.traceExit("PQDN");
            return RRCode.DN;
        }
        return null;
    }

    private RRCode matchBase64Token(final String tokenText) {
        if (inBase64 && BASE64_PATTERN.matcher(tokenText).matches()) {
            stringValue = tokenText.trim();
            logger.trace(stringValue);
            logger.traceExit("BASE64");
            return RRCode.BASE64;
        }
        return null;
    }

    private RRCode classifyWordToken(final String tokenText) {
        logger.trace("a = " + tokenText);

        // Inside base64 data, a piece such as "1234", "BEEF" or "NS" is
        // still data, not a number, hex or a type.
        final RRCode base64 = matchBase64Token(tokenText);
        if (base64 != null) {
            return base64;
        }

        final RRCode knownToken = lookupKnownToken(tokenText);
        if (knownToken != null) {
            return knownToken;
        }

        final RRCode matchedToken = matcher(tokenText);
        logger.traceExit(matchedToken);
        return matchedToken;
    }

    private RRCode lookupKnownToken(final String tokenText) {
        return tokens.get(tokenText);
    }

    private RRCode classifyStreamToken(final int rawToken) {
        switch (rawToken) {
            case '"':
                stringValue = st.sval;
                logger.trace(stringValue);
                logger.traceExit("STRING");
                return RRCode.STRING;
            case StreamTokenizer.TT_EOF:
                logger.traceExit("EOF");
                return RRCode.EOF;
            case StreamTokenizer.TT_NUMBER:
                // numbers are counted as words...
                logger.traceExit("NOTOK");
                return RRCode.NOTOK;
            case StreamTokenizer.TT_WORD:
                return classifyWordToken(st.sval);
            case '@':
                stringValue = origin;
                logger.trace(stringValue);
                logger.traceExit("AT");
                return RRCode.DN;
            case '{':
                logger.traceExit("LCURLY");
                return RRCode.LCURLY;
            case '}':
                logger.traceExit("RCURLY");
                return RRCode.RCURLY;
            case '(':
                logger.traceExit("LPAREN");
                return RRCode.LPAREN;
            case ')':
                logger.traceExit("RPAREN");
                return RRCode.RPAREN;
            case '*':
                logger.traceExit("STAR");
                return RRCode.STAR;
            default:
                logger.info("Unknown token at line " + st.lineno() + ": " + rawToken);
                logger.traceExit("NOTOK");
                return RRCode.NOTOK;
        }
    }

    @edu.umd.cs.findbugs.annotations.SuppressFBWarnings("SF_SWITCH_FALLTHROUGH")
    private void calculateMDWM(final String a) {
        intValue = Integer.parseInt(a.substring(0, a.length() - 1));


        char MDWM = a.charAt(a.length() - 1);
        switch (MDWM) {
            case 'W':
                intValue *= DAYSINWEEK;    // fall through
            case 'D':
                intValue *= HOURSINDAY;   // fall through
            case 'H':
                intValue *= MINUTESINHOUR;   // fall through
            case 'M':
                intValue *= SECONDSINMINUTE;
                break;
            default:
                logger.error("Shouldn't get here");
        }
    }

    private void calculateDate(final String a) {
        try {
            SimpleDateFormat sdf = new SimpleDateFormat("yyyyMMddHHmmss:z");
            Date dt = sdf.parse(a + ":UTC");
            logger.trace(dt);
            long epoch = dt.getTime();
            intValue = (int) (epoch / 1000);
            logger.trace(Integer.toHexString(intValue));
        }
        catch(ParseException e){
            throw parseFailure("Invalid date token: " + a);
        }
    }

    private int getOneWord() {
        final int t;

        try {
            t = st.nextToken();
        } catch (IOException e) {
            logger.info("Error while reading token on line "
                    + st.lineno() + ": " + e);
            logger.traceExit("NOTOK");
            return NOTOK;
        }

        logger.traceExit(t);
        return t;
    }

    RRCode getNextToken() {
        final int rawToken = getOneWord();
        logger.trace("t = " + rawToken);
        return classifyStreamToken(rawToken);
    }

    private void doInclude() throws UnsupportedEncodingException {
        logger.traceEntry();

        // do this at a low level so that the rest of parsing isn't messed
        // up.

        final int t = getOneWord();
        if (t != StreamTokenizer.TT_WORD) {
            throw parseFailure("Expecting include path after $INCLUDE at line " + st.lineno());
        }

        final String includePath = st.sval;
        final File includeFile = resolveIncludeFile(includePath);
        final String includeContext = includeContextString();

        final File canonicalIncludeFile;
        try {
            canonicalIncludeFile = includeFile.getCanonicalFile();
        } catch (IOException e) {
            logger.info("Cannot resolve $INCLUDE file at line " + st.lineno()
                    + ": " + includePath + " (context: " + includeContext + ")");
            return;
        }
        final String canonicalIncludePath = canonicalIncludeFile.getPath();

        if (includeStack.size() >= MAX_INCLUDE_DEPTH) {
            logger.warn("Skipping $INCLUDE due to max depth " + MAX_INCLUDE_DEPTH
                    + " at line " + st.lineno() + ": " + canonicalIncludePath
                    + " (context: " + includeContext + ")");
            return;
        }

        if (includeStack.contains(canonicalIncludePath)) {
            logger.warn("Skipping recursive $INCLUDE cycle at line " + st.lineno()
                    + ": " + canonicalIncludePath + " (context: " + includeContext + ")");
            return;
        }

        // save the old one so we can get back to it.  if we're called
        // recursively, we're still good to go...
        final StreamTokenizer old = st;
        final File oldIncludeDirectory = includeDirectory;

        final FileInputStream in;
        try {
            in = new FileInputStream(canonicalIncludeFile);
        } catch (FileNotFoundException e) {
            logger.info("Cannot open $INCLUDE file at line " + st.lineno()
                    + ": " + includePath + " (context: " + includeContext + ")");
            return;
        }

        includeStack.push(canonicalIncludePath);
        try {
            st = new StreamTokenizer(new InputStreamReader(in, "UTF-8"));
            includeDirectory = canonicalIncludeFile.getParentFile();
            initTokenizer(st);
            RRs();
        } finally {
            includeStack.pop();
            st = old;
            includeDirectory = oldIncludeDirectory;
            try {
                in.close();
            } catch (IOException ignored) {
                logger.debug("Unable to close $INCLUDE file: " + canonicalIncludePath);
            }
        }

        logger.traceExit();
    }

    private File resolveIncludeFile(final String includePath) {
        final File includeFile = new File(includePath);
        if (includeFile.isAbsolute() || includeDirectory == null) {
            return includeFile;
        }
        return new File(includeDirectory, includePath);
    }

    private String includeContextString() {
        if (includeStack.isEmpty()) {
            return "<root>";
        }
        return String.join(" -> ", includeStack);
    }

    boolean isARR(final RRCode which) {
        final boolean isRecordToken = RR_TOKENS.contains(which);
        logger.traceExit(isRecordToken);
        return isRecordToken;
    }

    private void dispatchRecord(final RRCode t) {
        logger.traceEntry(new ObjectMessage(t));

        if (t == RRCode.A6) {
            skipDeprecatedA6Record();
            return;
        }

        // Sync context state before dispatching
        context.setCurrentName(currentName);
        context.setCurrentTTL(currentTTL);
        context.setGlobalTTL(globalTTL);
        context.setSOATTL(SOATTL);
        context.setSOAMinimumTTL(SOAMinimumTTL);

        RecordParser parser = RecordParserRegistry.getParser(t);
        if (parser != null) {
            try {
                parser.parse(this, context);
                // Sync context state back after dispatching (for state mutations like SOA TTL)
                SOATTL = context.getSOATTL();
                SOAMinimumTTL = context.getSOAMinimumTTL();
            } catch (Exception e) {
                failed = true;
                logger.warn("Failed to parse " + t + " at line " + st.lineno(), e);
            }
        } else {
            logger.info("At line " + st.lineno() + ", didn't recognize: " + t);
        }
    }

    private void skipDeprecatedA6Record() {
        // deprecated
        getNextToken();
    }

    private int CalcTTL() {
        // A TTL written on the line is the record's own (RFC 1035 section
        // 5.1), even if it is lower than the SOA's: a record that is about
        // to change is given a short TTL so caches let go of it quickly.
        if (currentTTL != -1) {
            return currentTTL;
        } else if (globalTTL != -1) {
            return globalTTL;
        } else if (SOATTL != -1) {
            return SOATTL;
        } else {
            return SOAMinimumTTL;
        }
    }

    private boolean isReverseLookupOrigin() {
        return origin.endsWith(".arpa") || origin.endsWith(".int");
    }

    private boolean handleDirectiveToken(final RRCode token) throws UnsupportedEncodingException {
        final boolean isDirective = RRCode.INCLUDE == token || RRCode.ORIGIN == token
                || RRCode.TTL == token;
        if (isDirective && !directivesAllowed) {
            throw parseFailure("Refusing " + token + " in a single record at line " + st.lineno());
        }

        switch (token) {
            case INCLUDE:
                doInclude();
                return true;
            case ORIGIN:
                origin = getDomain();
                return true;
            case TTL:
                globalTTL = getInt("TTL");
                return true;
            default:
                return false;
        }
    }

    private void parseOneRecord(final RRCode startToken) {
        boolean done = false;
        boolean first = true;
        RRCode token = startToken;

        currentTTL = -1;

        // read to the end of this RR
        while (!done) {
            logger.trace(token);

            if (isImmediateRecordToken(token)) {
                handleImmediateRecordToken(token);
                done = true;
                first = false;
                continue;
            }

            switch (token) {
                case DN:
                case INADDR:
                    token = handleNameToken();
                    break;
                case HEX:
                    // A name like "a" or "cafe" that is also a hex number.
                    stringValue = relativeName(stringValue);
                    token = handleNameToken();
                    break;
                case IN:
                    token = handleInToken();
                    break;
                case INT: {
                    final RecordProgress progress = handleIntegerToken(first);
                    token = progress.token;
                    done = progress.done;

                    break;
                }
                default:
                    logger.info("At line " + st.lineno()
                            + ", didn't recognize: " + token);
                    done = true;
                    break;
            }
            first = false;
        }
    }

    private RRCode handleNameToken() {
        currentName = stringValue;
        return getNextToken();
    }

    private RRCode handleInToken() {
        RRCode token = getNextToken();
        if (token == RRCode.INT) {
            currentTTL = intValue;
            token = getNextToken();
        }
        return token;
    }

    private boolean isImmediateRecordToken(final RRCode token) {
        switch (token) {
            case A:
            case AAAA:
            case NS:
            case CNAME:
            case SOA:
            case TXT:
            case HINFO:
            case MX:
            case A6:
            case PTR:
            case SRV:
            case DS:
            case RRSIG:
            case NSEC:
            case NSEC3:
            case NSEC3PARAM:
            case DNSKEY:
            case TLSA:
            case CAA:
                return true;
            default:
                return false;
        }
    }

    private void handleImmediateRecordToken(final RRCode token) {
        currentTTL = CalcTTL();
        dispatchRecord(token);
    }

    private RecordProgress handleIntegerToken(final boolean firstRecord) {
        final int temp = intValue;
        RRCode nextToken = getNextToken();
        logger.trace("t = " + nextToken);

        // ptr ttl in
        // ptr in ttl
        if (firstRecord && isReverseLookupOrigin()) {
            currentName = relativeName(String.valueOf(temp));
            logger.trace(currentName);

            if (nextToken == RRCode.INT) {
                currentTTL = intValue;
                nextToken = getNextToken();
            }
            return new RecordProgress(nextToken, false);
        }

        if (nextToken == RRCode.IN) {
            currentTTL = temp;
            return new RecordProgress(nextToken, false);
        }

        if (isARR(nextToken)) {
            currentTTL = temp;
            dispatchRecord(nextToken);
            return new RecordProgress(nextToken, true);
        }

        currentName = relativeName(String.valueOf(temp));
        return new RecordProgress(nextToken, false);
    }

    void RRs() throws UnsupportedEncodingException {
        currentName = origin;

        RRCode t = getNextToken();

        try {
            while (t != RRCode.EOF) {
                logger.trace(t);

                t = parseTokenAndGetNext(t);
            }
        } catch (IllegalArgumentException IAE) {
            failed = true;
            if (!directivesAllowed) {
                // forOneRecord's caller reports the line it couldn't read,
                // once and saying which; a zone file's failure is louder.
                logger.debug(IAE.getMessage());
                return;
            }
            logger.catching(IAE);
            logger.fatal("Skipping: " + zone.getName());
        }
    }

    /** Whether anything in the text couldn't be read, though the rest was. */
    boolean failed() {
        return failed;
    }

    private RRCode parseTokenAndGetNext(final RRCode token)
            throws UnsupportedEncodingException {
        if (handleDirectiveToken(token)) {
            return getNextToken();
        }

        // 5.1. Format
        // [name]        [ttl]        [class]        type        data
        // [name]        [class]        [ttl]        type        data
        // 1                IN        1H        PTR        @
        // 1) name ttl class type data
        // 2) name class type data
        // 3) name type data
        // 4) ttl class type data
        // 5) ttl type data
        // 6) class type data
        // 7) type data
        parseOneRecord(token);
        return getNextToken();
    }

    int getInt(final String message) {
        RRCode token = getNextToken();
        ensureToken(token, RRCode.INT, message);
        return intValue;
    }

    void getLeftParen() {
        RRCode token = getNextToken();
        ensureToken(token, RRCode.LPAREN, "left paren");
    }

    /**
     * Parentheses only let a record go on over several lines (RFC 1035
     * section 5.1), so they may or may not be there.  Reads a "(" if there
     * is one, and says whether there was.
     */
    /** Read the last word again, for the next record. */
    void pushBack() {
        st.pushBack();
    }

    boolean optionalLeftParen() {
        // Only look at the next character: if it isn't "(", it starts the
        // record's data, such as base64, which isn't an ordinary word and
        // would be reported as an unknown token.
        if ('(' == getOneWord()) {
            return true;
        }
        st.pushBack();
        return false;
    }

    /**
     * The base64 words that end a DNSKEY or RRSIG record, joined.  With
     * parentheses they end at the ")"; without, at the first word that
     * isn't base64, which is pushed back for the next record.
     */
    String getBase64(final boolean inParentheses) {
        if (!inParentheses) {
            return getBase64ToEndOfLine();
        }
        final StringBuilder base64 = new StringBuilder();
        setInBase64(true);
        RRCode token;
        while (RRCode.BASE64 == (token = getNextToken())) {
            base64.append(stringValue);
        }
        setInBase64(false);
        ensureToken(token, RRCode.RPAREN, "right paren");
        return base64.toString();
    }

    /*
    Without parentheses a record ends with its line.  That matters here,
    since the next line may start with a name such as "www", which is also
    good base64.  So for once the tokenizer reports the ends of lines.
    */
    private String getBase64ToEndOfLine() {
        final StringBuilder base64 = new StringBuilder();
        st.eolIsSignificant(true);
        try {
            int raw;
            while (StreamTokenizer.TT_WORD == (raw = getOneWord())) {
                base64.append(st.sval);
            }
            if (StreamTokenizer.TT_EOL != raw) {
                st.pushBack();
            }
        } finally {
            st.eolIsSignificant(false);
        }
        return base64.toString();
    }

    /**
     * Hex data that may be broken into words, as dnssec-signzone writes a DS
     * record's digest.  Hex digits are also base64 characters, so the words
     * are read the same way, then checked.
     */
    String getHexData(final boolean inParentheses) {
        final String hex = getBase64(inParentheses);
        if (!HEX_PATTERN.matcher(hex).matches() || hex.length() % 2 != 0) {
            throw parseFailure("Expecting hexadecimal at line " + st.lineno());
        }
        return hex;
    }

    /** The ")" that ends a record begun with "(", if it was. */
    void endParentheses(final boolean inParentheses) {
        if (inParentheses) {
            getRightParen();
        }
    }

    void getRightParen() {
        RRCode token = getNextToken();
        ensureToken(token, RRCode.RPAREN, "right paren");
    }

    String getString() {
        RRCode token = getNextToken();
        ensureToken(token, RRCode.STRING, "string");
        return stringValue;
    }

    /**
     * One word as written, in quotes or not, such as a CAA record's tag
     * (issue) or value ("letsencrypt.org").  Unlike getDomain, nothing is
     * added to it.
     */
    String getWord() {
        final int raw = getOneWord();
        if (StreamTokenizer.TT_WORD == raw || '"' == raw) {
            return st.sval;
        }
        throw parseFailure("Expecting a word at line " + st.lineno());
    }

    /**
     * One or more quoted strings, as in TXT "first" "second", or in
     * parentheses over several lines (RFC 1035 section 5.1).  Without
     * parentheses it reads one token past the last string, then pushes it
     * back for the next record.
     */
    List<String> getStrings() {
        final List<String> strings = new ArrayList<>();
        if (RRCode.LPAREN == getNextToken()) {
            RRCode token = getNextToken();
            while (RRCode.STRING == token) {
                strings.add(stringValue);
                token = getNextToken();
            }
            ensureToken(token, RRCode.RPAREN, "string or )");
            if (strings.isEmpty()) {
                throw parseFailure("Expecting at least one string at line " + st.lineno());
            }
            return strings;
        }
        st.pushBack();

        strings.add(getString());
        while (RRCode.STRING == getNextToken()) {
            strings.add(stringValue);
        }
        st.pushBack();
        return strings;
    }

    String getDomain() {
        RRCode token = getNextToken();
        if (RRCode.HEX == token) {
            // A name like "beef" that is also a hex number.
            return relativeName(stringValue);
        }
        ensureToken(token, RRCode.DN, "domain");
        return stringValue;
    }

    /**
     * A name without a final dot is relative to the origin, as the PQDN
     * pattern makes them: "www" in example.com is www.example.com.  In
     * the root zone ("") the name is already whole.
     */
    private String relativeName(final String name) {
        if (origin.isEmpty()) {
            return name;
        }
        return name + "." + origin;
    }

    /**
     * An NSEC3 salt: hex, or "-" for none (RFC 5155 section 3.3), which
     * comes back empty.  A salt may be all digits or look like a name, so
     * it's read as a plain word.
     */
    String getSalt() {
        final int raw = getOneWord();
        if ('-' == raw) {
            return "";
        }
        if (StreamTokenizer.TT_WORD == raw && HEX_PATTERN.matcher(st.sval).matches()
                && st.sval.length() % 2 == 0) {
            return st.sval;
        }
        throw parseFailure("Expecting a salt in hexadecimal, or -, at line " + st.lineno());
    }

    /** A hashed name in NSEC3's base32hex (RFC 5155 section 3.3). */
    String getBase32Hex() {
        final String word = getWord();
        if (!Base32Hex.isBase32Hex(word)) {
            throw parseFailure("Expecting base32hex at line " + st.lineno());
        }
        return word;
    }

    String getHex() {
        RRCode token = getNextToken();
        ensureToken(token, RRCode.HEX, "hexadecimal");
        return stringValue;
    }

    int getDate() {
        RRCode token = getNextToken();
        ensureToken(token, RRCode.DATE, "date");
        return intValue;
    }

    String getIPV4ADDR() {
        RRCode token = getNextToken();
        ensureToken(token, RRCode.IPV4ADDR, "IPV4ADDR");
        return stringValue;
    }

    String getIPV6ADDR() {
        RRCode token = getNextToken();
        ensureToken(token, RRCode.IPV6ADDR, "IPV6ADDR");
        return stringValue;
    }

    void ensureToken(final RRCode actual, final RRCode expected, final String message) {
        if (actual != expected) {
            throw parseFailure("Expecting " + message + " at line " + st.lineno());
        }
    }

    private IllegalArgumentException parseFailure(final String message) {
        logger.warn(message);
        return new IllegalArgumentException(message);
    }

    // Package-private accessors for RecordParser strategies
    String getStringValue() {
        return stringValue;
    }

    void setInBase64(final boolean value) {
        inBase64 = value;
    }
}
