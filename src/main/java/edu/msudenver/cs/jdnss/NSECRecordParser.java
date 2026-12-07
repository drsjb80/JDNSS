package edu.msudenver.cs.jdnss;

import java.util.EnumSet;
import java.util.Set;

final class NSECRecordParser implements RecordParser {
    @Override
    public void parse(final Parser parser, final ParsingContext context) throws Exception {
        boolean paren = false;

        String nextDomainName = parser.getDomain();

        RRCode a = parser.getNextToken();

        if (a == RRCode.LPAREN) {
            paren = true;
            a = parser.getNextToken();
        }

        Set<RRCode> resourceRecords = EnumSet.noneOf(RRCode.class);
        while (parser.isARR(a)) {
            resourceRecords.add(a);
            a = parser.getNextToken();
        }

        // The word that ended the list of types: ")", or the start of the
        // next record, which is put back for it.
        if (paren) {
            parser.ensureToken(a, RRCode.RPAREN, "right paren");
        } else {
            parser.pushBack();
        }

        context.getZone().add(context.getCurrentName(), new NSECRR(context.getCurrentName(), context.getCurrentTTL(), nextDomainName,
            resourceRecords));
    }
}
