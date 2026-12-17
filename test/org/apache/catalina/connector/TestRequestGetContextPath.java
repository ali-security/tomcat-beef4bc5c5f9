/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License.  You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.apache.catalina.connector;

import javax.servlet.ServletContext;

import org.junit.Assert;
import org.junit.Test;

import org.apache.catalina.Context;
import org.easymock.EasyMock;

/**
 * Tests for {@link Request#getContextPath()}.
 */
public class TestRequestGetContextPath {

    @Test
    public void testGetContextPathRoot() {
        doTestGetContextPath("", "/foo/bar", "");
    }


    @Test
    public void testGetContextPathSimple() {
        doTestGetContextPath("/examples", "/examples/async/async0", "/examples");
    }


    @Test
    public void testGetContextPathNoServletPath() {
        doTestGetContextPath("/examples", "/examples", "/examples");
    }


    @Test
    public void testGetContextPathMultiSegment() {
        doTestGetContextPath("/a/b", "/a/b/c/d", "/a/b");
    }


    @Test
    public void testGetContextPathPathParameters() {
        doTestGetContextPath("/examples", "/examples;a=b/async/async0", "/examples;a=b");
    }


    @Test
    public void testGetContextPathEncoded() {
        doTestGetContextPath("/ex amples", "/ex%20amples/async/async0", "/ex%20amples");
    }


    @Test
    public void testGetContextPathMultipleSlashes() {
        doTestGetContextPath("/examples", "/examples//async/async0", "/examples");
    }


    /*
     * The context path is reached via a path that is normalized by the container.
     */
    @Test
    public void testGetContextPathLeadingDotSegments() {
        doTestGetContextPath("/examples", "/a/b/../../examples/async/async0", "/a/b/../../examples");
    }


    /*
     * The first candidate that matches is followed by '..' so the context path must be longer. If it isn't, the
     * remainder of the URI is not within the context.
     */
    @Test
    public void testGetContextPathDotSegmentsAfterContext() {
        doTestGetContextPath("/examples", "/examples/../examples/async/async0", "/examples/../examples");
    }


    @Test
    public void testGetContextPathDotSegmentsAfterContextRepeated() {
        doTestGetContextPath("/examples", "/examples/../examples/../examples/async/async0",
                "/examples/../examples/../examples");
    }


    @Test
    public void testGetContextPathEncodedDotSegmentsAfterContext() {
        doTestGetContextPath("/examples", "/examples/%2e%2e/examples/async/async0", "/examples/%2e%2e/examples");
        doTestGetContextPath("/examples", "/examples/.%2E/examples/async/async0", "/examples/.%2E/examples");
    }


    @Test
    public void testGetContextPathDotSegmentsWithPathParameterAfterContext() {
        doTestGetContextPath("/examples", "/examples/..;x=y/examples/async/async0", "/examples/..;x=y/examples");
    }


    @Test
    public void testGetContextPathMultiSegmentDotSegmentsAfterContext() {
        doTestGetContextPath("/a/b", "/a/b/../b/c/d", "/a/b/../b");
    }


    /*
     * The dot segments that climb out of the context do not immediately follow the first match for the context path.
     */
    @Test
    public void testGetContextPathDotSegmentsLaterClimbOutOfContext() {
        doTestGetContextPath("/examples", "/examples/a/../../examples/async/async0", "/examples/a/../../examples");
        doTestGetContextPath("/examples", "/examples/a/b/c/../../../../examples/async/async0",
                "/examples/a/b/c/../../../../examples");
        doTestGetContextPath("/examples", "/examples/a/b/c/../../../../examples/a/../b",
                "/examples/a/b/c/../../../../examples");
    }


    /*
     * Enough dot segments to reach the context path but not to climb out of the context.
     */
    @Test
    public void testGetContextPathDotSegmentsReturnToContext() {
        doTestGetContextPath("/examples", "/examples/a/b/c/../../..", "/examples");
        doTestGetContextPath("/examples", "/examples/a/b/c/../../../d", "/examples");
    }


    /*
     * Dot segments that are within the servlet path / path info (do not climb out of the context) are not part of the
     * context path.
     */
    @Test
    public void testGetContextPathDotSegmentsWithinContext() {
        doTestGetContextPath("/examples", "/examples/foo/../bar", "/examples");
        doTestGetContextPath("/examples", "/examples/./bar", "/examples");
    }


    /*
     * If there is no longer candidate that matches, the first match is used rather than failing.
     */
    @Test
    public void testGetContextPathDotSegmentsNoLongerMatch() {
        doTestGetContextPath("/examples", "/examples/../x", "/examples");
        doTestGetContextPath("/examples", "/examples/..", "/examples");
        // More dot segments than there are segments (the request would be rejected before this point)
        doTestGetContextPath("/examples", "/examples/a/b/c/../../../../..", "/examples");
    }


    /*
     * Encoded solidus. The remainder of the URI must be decoded using the connector's configuration. If the encoded
     * characters are passed through they are part of a path segment (not separators) so there is no '..' segment and
     * the remainder does not leave the context.
     */
    @Test
    public void testGetContextPathEncodedSolidusPassThrough() {
        doTestGetContextPath("/test", "/test/a%2f..%2f..%2ftest/target", "/test", "passthrough");
    }


    @Test
    public void testGetContextPathEncodedSolidusDecode() {
        // The encoded solidus are separators so the remainder does leave the context
        doTestGetContextPath("/test", "/test/a%2f..%2f..%2ftest/target", "/test/a%2f..%2f..%2ftest", "decode");
    }


    @Test
    public void testGetContextPathEncodedSolidusReject() {
        // Such requests are rejected before this method would be called. It must not fail.
        doTestGetContextPath("/test", "/test/a%2f..%2f..%2ftest/target", "/test", "reject");
    }


    /*
     * The candidates for the context path must be decoded using the connector's configuration too. If the encoded
     * solidus are passed through, test%2fx is a single segment so /test/../test%2fx/.. does not return to /test.
     */
    @Test
    public void testGetContextPathEncodedSolidusPassThroughCandidates() {
        doTestGetContextPath("/test", "/test/../test%2fx/../test/target", "/test/../test%2fx/../test",
                "passthrough");
    }


    @Test
    public void testGetContextPathEncodedSolidusDecodeCandidates() {
        // test%2fx is test/x so /test/../test%2fx/.. does return to /test
        doTestGetContextPath("/test", "/test/../test%2fx/../test/target", "/test/../test", "decode");
    }


    /*
     * If the connector decodes encoded solidus they are path separators so the context path may end at one.
     */
    @Test
    public void testGetContextPathContextPathEndsAtEncodedSolidus() {
        doTestGetContextPath("/test", "/test%2fx/target", "/test", "decode");
    }


    @Test
    public void testGetContextPathContextPathContainsEncodedSolidus() {
        doTestGetContextPath("/a/b", "/a%2fb/target", "/a%2fb", "decode");
    }


    /*
     * Path parameters are removed before the URI is decoded so an encoded solidus or reverse solidus within a path
     * parameter is not a separator.
     */
    @Test
    public void testGetContextPathEncodedSeparatorInPathParameter() {
        doTestGetContextPath("/test", "/test;v=%5cignored/target", "/test;v=%5cignored", "decode");
        doTestGetContextPath("/test", "/test;v=%2fignored/target", "/test;v=%2fignored", "decode");
        doTestGetContextPath("/test", "/test;a=%2f;b=%5c/target", "/test;a=%2f;b=%5c", "decode");
        doTestGetContextPath("/a/b", "/a;x=%2f/b;y=%5c/c", "/a;x=%2f/b;y=%5c", "decode");
    }


    @Test
    public void testGetContextPathEncodedSeparatorInPathParameterAfterContext() {
        doTestGetContextPath("/test", "/test/target;v=%2fx", "/test", "decode");
        doTestGetContextPath("/test", "/test/..;v=%2f/test/target", "/test/..;v=%2f/test", "decode");
    }


    @Test
    public void testGetContextPathPathParameterToEndOfUri() {
        doTestGetContextPath("/test", "/test;v=%2f", "/test;v=%2f", "decode");
    }


    @Test
    public void testGetContextPathEncodedSeparatorsNotDecoded() {
        // An encoded solidus is not a separator unless the connector decodes it
        doTestGetContextPath("/test", "/test/x%2fy%5cz", "/test", "passthrough");
    }


    /*
     * A long run of adjacent slashes must not result in one candidate context path per slash.
     */
    @Test(timeout = 30000)
    public void testGetContextPathManySlashes() {
        StringBuilder slashes = new StringBuilder();
        for (int i = 0; i < 100000; i++) {
            slashes.append('/');
        }
        String prefix = "/foo" + slashes + "../examples";
        doTestGetContextPath("/examples", prefix + "/async/async0", prefix);
    }


    private static void doTestGetContextPath(String canonicalContextPath, String requestUri, String expected,
            String encodedSolidusHandling) {
        Connector connector = new Connector();
        connector.setEncodedSolidusHandling(encodedSolidusHandling);
        doTestGetContextPath(canonicalContextPath, requestUri, expected, connector);
    }


    private static void doTestGetContextPath(String canonicalContextPath, String requestUri, String expected) {
        doTestGetContextPath(canonicalContextPath, requestUri, expected, new Connector());
    }


    private static void doTestGetContextPath(String canonicalContextPath, final String requestUri, String expected,
            Connector connector) {
        final ServletContext servletContext = EasyMock.createMock(ServletContext.class);
        EasyMock.expect(servletContext.getContextPath()).andStubReturn(canonicalContextPath);
        final Context context = EasyMock.createMock(Context.class);
        EasyMock.expect(Boolean.valueOf(context.getAllowMultipleLeadingForwardSlashInPath())).andStubReturn(
                Boolean.FALSE);
        EasyMock.replay(servletContext, context);

        Request request = new Request(connector) {
            @Override
            public ServletContext getServletContext() {
                return servletContext;
            }

            @Override
            public Context getContext() {
                return context;
            }

            @Override
            public String getRequestURI() {
                return requestUri;
            }
        };
        request.getMappingData().contextSlashCount = (int) canonicalContextPath.chars().filter(c -> c == '/').count();

        Assert.assertEquals(requestUri, expected, request.getContextPath());
    }
}
