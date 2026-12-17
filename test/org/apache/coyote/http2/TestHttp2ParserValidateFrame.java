/*
 *  Licensed to the Apache Software Foundation (ASF) under one or more
 *  contributor license agreements.  See the NOTICE file distributed with
 *  this work for additional information regarding copyright ownership.
 *  The ASF licenses this file to You under the Apache License, Version 2.0
 *  (the "License"); you may not use this file except in compliance with
 *  the License.  You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 *  Unless required by applicable law or agreed to in writing, software
 *  distributed under the License is distributed on an "AS IS" BASIS,
 *  WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *  See the License for the specific language governing permissions and
 *  limitations under the License.
 */
package org.apache.coyote.http2;

import java.lang.reflect.Proxy;

import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;

/*
 * Frames with multiple errors must be rejected with the most serious error. In particular, a frame that is not of the
 * expected type (e.g. the frame that follows the client connection preface, which must be a SETTINGS frame) must
 * still trigger a ConnectionException if it is invalid in a way that is fatal to the connection, rather than a
 * StreamException for the unexpected type which would allow processing of the connection to continue.
 */
public class TestHttp2ParserValidateFrame {

    private static final int MAX_FRAME_SIZE = ConnectionSettingsBase.DEFAULT_MAX_FRAME_SIZE;

    private Http2Parser parser;


    @Before
    public void createParser() {
        Http2Parser.Input input = (Http2Parser.Input) Proxy.newProxyInstance(Http2Parser.Input.class.getClassLoader(),
                new Class<?>[] { Http2Parser.Input.class }, (proxy, method, args) -> {
                    if ("getMaxFrameSize".equals(method.getName())) {
                        return Integer.valueOf(MAX_FRAME_SIZE);
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
        Http2Parser.Output output = (Http2Parser.Output) Proxy.newProxyInstance(
                Http2Parser.Output.class.getClassLoader(), new Class<?>[] { Http2Parser.Output.class },
                (proxy, method, args) -> {
                    if ("getHpackDecoder".equals(method.getName())) {
                        return null;
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
        parser = new Http2Parser("-1", input, output);
    }


    @Test
    public void testOversizedFrameWhenSettingsExpected() {
        // Oversized HEADERS frame sent where the SETTINGS frame that must follow the preface is expected
        doTestConnectionError(FrameType.SETTINGS, FrameType.HEADERS, 3, 0, MAX_FRAME_SIZE + 1,
                Http2Error.FRAME_SIZE_ERROR);
    }


    @Test
    public void testOversizedDataFrameWhenSettingsExpected() {
        doTestConnectionError(FrameType.SETTINGS, FrameType.DATA, 3, 0, MAX_FRAME_SIZE * 2,
                Http2Error.FRAME_SIZE_ERROR);
    }


    @Test
    public void testOversizedSettingsFrame() {
        // 16386 is a multiple of 6 so only the size limit is exceeded
        doTestConnectionError(FrameType.SETTINGS, FrameType.SETTINGS, 0, 0, MAX_FRAME_SIZE + 2,
                Http2Error.FRAME_SIZE_ERROR);
    }


    @Test
    public void testSettingsOnNonZeroStream() {
        doTestConnectionError(FrameType.SETTINGS, FrameType.SETTINGS, 1, 0, 0, Http2Error.PROTOCOL_ERROR);
    }


    @Test
    public void testPingInvalidSizeWhenSettingsExpected() {
        doTestConnectionError(FrameType.SETTINGS, FrameType.PING, 0, 0, 7, Http2Error.FRAME_SIZE_ERROR);
    }


    @Test
    public void testDataOnStreamZeroWhenSettingsExpected() {
        doTestConnectionError(FrameType.SETTINGS, FrameType.DATA, 0, 0, 10, Http2Error.PROTOCOL_ERROR);
    }


    @Test
    public void testUnexpectedFrameTypeOtherwiseValid() {
        // A frame that is valid apart from not being the expected type still triggers a StreamException
        try {
            parser.validateFrame(FrameType.SETTINGS, FrameType.HEADERS, 3, 0, 10);
            Assert.fail("Expected a StreamException");
        } catch (StreamException se) {
            Assert.assertEquals(Http2Error.PROTOCOL_ERROR, se.getError());
        } catch (Http2Exception e) {
            Assert.fail("Expected a StreamException but was [" + e.getClass().getName() + "]");
        }
    }


    @Test
    public void testValidSettingsFrame() throws Http2Exception {
        parser.validateFrame(FrameType.SETTINGS, FrameType.SETTINGS, 0, 0, 6);
    }


    private void doTestConnectionError(FrameType expected, FrameType frameType, int streamId, int flags,
            int payloadSize, Http2Error expectedError) {
        try {
            parser.validateFrame(expected, frameType, streamId, flags, payloadSize);
            Assert.fail("Expected a ConnectionException");
        } catch (ConnectionException ce) {
            Assert.assertEquals(expectedError, ce.getError());
        } catch (Http2Exception e) {
            Assert.fail("Expected a ConnectionException but was [" + e.getClass().getName() + "]");
        }
    }
}
