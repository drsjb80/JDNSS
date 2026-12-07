package edu.msudenver.cs.jdnss;

final class SOARecordParser implements RecordParser {
    @Override
    public void parse(final Parser parser, final ParsingContext context) throws Exception {
        final int ttl = context.getCurrentTTL();
        context.setSOATTL(ttl);

        final String mname = parser.getDomain();
        final String rname = parser.getDomain();
        final boolean inParentheses = parser.optionalLeftParen();
        final int serial = parser.getInt("serial");
        final int refresh = parser.getInt("refresh");
        final int retry = parser.getInt("retry");
        final int expire = parser.getInt("expire");
        final int minimum = parser.getInt("minimum");
        parser.endParentheses(inParentheses);

        context.setSOAMinimumTTL(minimum);

        // With no $TTL and no TTL on this line, nothing gave the SOA a TTL
        // (-1, which goes out as 4294967295 seconds).  Use its own minimum
        // field instead, as BIND does: the minimum is the zone's default TTL
        // in older zone files.  SOATTL above stays -1 on purpose, so records
        // that follow are treated just as before.
        final int soaTTL = -1 == ttl ? minimum : ttl;

        context.getZone().add(context.getCurrentName(),
            new SOARR(context.getCurrentName(), mname, rname, serial, refresh, retry, expire, minimum, soaTTL));
    }
}
