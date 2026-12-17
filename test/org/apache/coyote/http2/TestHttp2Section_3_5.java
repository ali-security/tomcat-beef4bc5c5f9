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

import java.io.IOException;
import java.net.SocketTimeoutException;

import org.junit.Assert;
import org.junit.Test;

public class TestHttp2Section_3_5 extends Http2TestBase {

    @Test
    public void testNoConnectionPreface() throws Exception {
        enableHttp2();
        configureAndStartWebApplication();
        openClientConnection();
        doHttpUpgrade();

        // Server settings
        parser.readFrame();
        Assert.assertEquals("0-Settings-[3]-[200]\n" + "0-Settings-End\n", output.getTrace());
        output.clearTrace();

        // Should send client preface here. This will trigger an error.
        // Send two pings (2*(9+8)=34 bytes) as server looks for entire preface
        // of 24 bytes.
        sendPing();
        // Depending on timing, this ping may fail after the header has been
        // sent but before the ping body since:
        // 9 (ping 1 header) + 8 (ping 1 body) + 9 (ping 2 header) = 26 which
        // which is enough data for the server to determine that the preface is
        // invalid and close the connection. A subsequent attempt to send ping 2
        // body will fail.
        try {
            sendPing();
        } catch (IOException e) {
            // Ignore
        }

        // If the client preface had been valid, this would be an
        // acknowledgement. Of the settings. As the preface was invalid, it
        // should be a GOAWAY frame.
        try {
            parser.readFrame();
            Assert.assertTrue(output.getTrace(), output.getTrace().startsWith("0-Goaway-[1]-[1]-["));
        } catch (IOException ioe) {
            // Ignore
            // This is expected on some platforms and depends on timing. Once
            // the server closes the connection the client may see an exception
            // when trying to read the GOAWAY frame.
        }
    }


    /*
     * The client preface is followed by an oversized frame of the wrong type rather than the required SETTINGS frame.
     * The oversized frame must trigger a connection error. If the wrong frame type is reported first, the error is
     * treated as a stream error and the server tries to read a payload larger than its read buffer which never
     * completes.
     */
    @Test
    public void testOversizedFrameInsteadOfSettings() throws Exception {
        enableHttp2();
        configureAndStartWebApplication();
        openClientConnection();
        doHttpUpgrade();

        int payloadSize = ConnectionSettingsBase.DEFAULT_MAX_FRAME_SIZE + 1;

        byte[] frameHeader = new byte[9];
        ByteUtil.setThreeBytes(frameHeader, 0, payloadSize);
        frameHeader[3] = FrameType.HEADERS.getIdByte();
        // No flags
        ByteUtil.set31Bits(frameHeader, 5, 3);

        // Valid preface start immediately followed by the oversized frame
        os.write(Http2Parser.CLIENT_PREFACE_START);
        os.write(frameHeader);
        os.flush();
        try {
            os.write(new byte[payloadSize]);
            os.flush();
        } catch (IOException ioe) {
            // Ignore. The server may have already closed the connection.
        }

        // The server must close the connection rather than continuing to try and read the oversized frame
        try {
            // Server settings followed by GOAWAY
            while (!output.getTrace().contains("-Goaway-")) {
                parser.readFrame();
            }
            Assert.assertTrue(output.getTrace(), output.getTrace().contains("0-Goaway-[1]-["));
        } catch (SocketTimeoutException ste) {
            Assert.fail("Server did not close the connection after receiving an oversized frame [" +
                    output.getTrace() + "]");
        } catch (IOException ioe) {
            // Expected on some platforms and depends on timing. Once the server
            // closes the connection the client may see an exception when
            // trying to read the GOAWAY frame.
        }
    }
}
