package edu.msudenver.cs.jdnss;

import org.junit.Assert;
import org.junit.Test;

public class ErrorCodesTest {

    @Test
    public void enumCodesMatchDnsRcodes() {
        Assert.assertEquals(0, ErrorCodes.NOERROR.code);
        Assert.assertEquals(1, ErrorCodes.FORMERROR.code);
        Assert.assertEquals(2, ErrorCodes.SERVFAIL.code);
        Assert.assertEquals(3, ErrorCodes.NAMEERROR.code);
        Assert.assertEquals(4, ErrorCodes.NOTIMPL.code);
        Assert.assertEquals(5, ErrorCodes.REFUSED.code);
        Assert.assertEquals(7, ErrorCodes.YXRRSET.code);
    }
}