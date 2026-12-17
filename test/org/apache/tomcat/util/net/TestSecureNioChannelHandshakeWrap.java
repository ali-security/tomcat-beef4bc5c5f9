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
package org.apache.tomcat.util.net;

import java.io.Closeable;
import java.io.IOException;
import java.lang.reflect.Field;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;

import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLEngineResult;
import javax.net.ssl.SSLEngineResult.HandshakeStatus;
import javax.net.ssl.SSLEngineResult.Status;
import javax.net.ssl.SSLSession;

import org.junit.After;
import org.junit.Assert;
import org.junit.Test;

import org.apache.tomcat.util.res.StringManager;

/**
 * Regression tests for CVE-2024-38286. A TLS peer that keeps triggering
 * post-handshake messages (e.g. TLS 1.3 key updates) drives the server's
 * {@link SSLEngine} into reporting {@link HandshakeStatus#NEED_WRAP} after
 * every {@code unwrap()}. If Tomcat never wraps that handshake data, or never
 * limits how much of it is queued, the data queued inside the SSLEngine grows
 * without bound.
 * <p>
 * The SSLEngine is replaced by a stub that consumes network input and reports
 * NEED_WRAP, which reproduces the attack without a real TLS peer.
 * {@link SecureNioChannel} must wrap the handshake data immediately when it
 * can and must refuse to queue a second pending wrap. It must clear that
 * state when application data is wrapped and when the channel is recycled
 * (CVE-2026-93446).
 */
public class TestSecureNioChannelHandshakeWrap {

    private static final StringManager sm = StringManager.getManager(SecureNioChannel.class);

    private ServerSocketChannel server;
    private SocketChannel client;
    private SocketChannel accepted;

    @After
    public void tearDown() {
        close(client);
        close(accepted);
        close(server);
    }


    // ---- SecureNioChannel (NIO) ---------------------------------------------

    /**
     * NEED_WRAP reported while previous handshake data has not yet been
     * written must be remembered once and rejected the second time rather
     * than letting the SSLEngine queue more handshake data.
     */
    @Test
    public void testNioReadRejectsPendingHandshakeWrap() throws Exception {
        NeedWrapSSLEngine engine = new NeedWrapSSLEngine();
        SecureNioChannel channel = createNioChannel(engine);
        markOutboundPending(channel);

        ByteBuffer dst = ByteBuffer.allocate(8192);
        // First NEED_WRAP: the wrap is deferred but must not fail
        channel.read(dst);
        Assert.assertTrue(getNeedHandshakeWrap(channel));

        // Second NEED_WRAP while a wrap is still pending: must fail
        sendFromPeer();
        try {
            channel.read(dst);
            Assert.fail("Expected an IOException for the pending handshake wrap");
        } catch (IOException ioe) {
            assertMessage("channel.nio.ssl.handshakeWrapPending", ioe);
        }
        Assert.assertEquals(0, engine.getWrapCount());
    }


    /**
     * The scattering read carries the same NEED_WRAP handling and must be
     * throttled too.
     */
    @Test
    public void testNioScatteringReadRejectsPendingHandshakeWrap() throws Exception {
        SecureNioChannel channel = createNioChannel(new NeedWrapSSLEngine());
        markOutboundPending(channel);

        ByteBuffer[] dsts = new ByteBuffer[] { ByteBuffer.allocate(8192) };
        channel.read(dsts, 0, 1);
        Assert.assertTrue(getNeedHandshakeWrap(channel));

        sendFromPeer();
        try {
            channel.read(dsts, 0, 1);
            Assert.fail("Expected an IOException for the pending handshake wrap");
        } catch (IOException ioe) {
            assertMessage("channel.nio.ssl.handshakeWrapPending", ioe);
        }
    }


    /**
     * When there is no outstanding network output the handshake data must be
     * wrapped (and so removed from the SSLEngine) straight away.
     */
    @Test
    public void testNioReadWrapsHandshakeDataImmediately() throws Exception {
        NeedWrapSSLEngine engine = new NeedWrapSSLEngine();
        SecureNioChannel channel = createNioChannel(engine);
        markOutboundEmpty(channel);

        ByteBuffer dst = ByteBuffer.allocate(8192);
        for (int i = 0; i < 5; i++) {
            if (i > 0) {
                sendFromPeer();
            }
            channel.read(dst);
            Assert.assertEquals(i + 1, engine.getWrapCount());
            Assert.assertFalse(getNeedHandshakeWrap(channel));
        }
    }


    /**
     * Wrapping application data also wraps any pending handshake data so the
     * pending flag must be cleared, otherwise a well-behaved client that
     * re-keys more than once would have its connection closed.
     */
    @Test
    public void testNioWriteClearsPendingHandshakeWrap() throws Exception {
        SecureNioChannel channel = createNioChannel(new NeedWrapSSLEngine());
        markOutboundPending(channel);

        ByteBuffer dst = ByteBuffer.allocate(8192);
        channel.read(dst);
        Assert.assertTrue(getNeedHandshakeWrap(channel));

        channel.write(ByteBuffer.wrap(new byte[16]));
        Assert.assertFalse(getNeedHandshakeWrap(channel));

        // A further NEED_WRAP is accepted again
        markOutboundPending(channel);
        sendFromPeer();
        channel.read(dst);
        Assert.assertTrue(getNeedHandshakeWrap(channel));
    }


    /**
     * Same as {@link #testNioWriteClearsPendingHandshakeWrap()} for the
     * gathering write.
     */
    @Test
    public void testNioGatheringWriteClearsPendingHandshakeWrap() throws Exception {
        SecureNioChannel channel = createNioChannel(new NeedWrapSSLEngine());
        markOutboundPending(channel);

        ByteBuffer dst = ByteBuffer.allocate(8192);
        channel.read(dst);
        Assert.assertTrue(getNeedHandshakeWrap(channel));

        channel.write(new ByteBuffer[] { ByteBuffer.wrap(new byte[16]) }, 0, 1);
        Assert.assertFalse(getNeedHandshakeWrap(channel));

        markOutboundPending(channel);
        sendFromPeer();
        channel.read(dst);
        Assert.assertTrue(getNeedHandshakeWrap(channel));
    }


    /**
     * A recycled channel must not inherit the pending flag of the previous
     * connection.
     */
    @Test
    public void testNioResetClearsPendingHandshakeWrap() throws Exception {
        SecureNioChannel channel = createNioChannel(new NeedWrapSSLEngine());
        markOutboundPending(channel);

        ByteBuffer dst = ByteBuffer.allocate(8192);
        channel.read(dst);
        Assert.assertTrue(getNeedHandshakeWrap(channel));

        channel.reset(accepted, null);
        Assert.assertFalse(getNeedHandshakeWrap(channel));

        // The first NEED_WRAP on the new connection must not fail
        channel.sslEngine = new NeedWrapSSLEngine();
        channel.handshakeComplete = true;
        markOutboundPending(channel);
        sendFromPeer();
        channel.read(dst);
        Assert.assertTrue(getNeedHandshakeWrap(channel));
    }

    // ---- Helpers ------------------------------------------------------------

    private SecureNioChannel createNioChannel(SSLEngine engine) throws IOException {
        server = ServerSocketChannel.open();
        server.socket().bind(new InetSocketAddress(InetAddress.getByName("localhost"), 0));
        client = SocketChannel.open(new InetSocketAddress(InetAddress.getByName("localhost"),
                server.socket().getLocalPort()));
        accepted = server.accept();
        accepted.configureBlocking(true);

        SecureNioChannel channel =
                new SecureNioChannel(new SocketBufferHandler(8192, 8192, false), new NioEndpoint());
        channel.reset(accepted, null);
        channel.sslEngine = engine;
        channel.handshakeComplete = true;

        // Network data that the SSLEngine will be asked to unwrap
        sendFromPeer();
        return channel;
    }


    private void sendFromPeer() throws IOException {
        ByteBuffer data = ByteBuffer.wrap(new byte[] { 1, 2, 3, 4, 5, 6, 7, 8 });
        while (data.hasRemaining()) {
            client.write(data);
        }
    }


    /*
     * Simulates handshake data from an earlier wrap that has not yet been
     * written to the network.
     */
    private static void markOutboundPending(SecureNioChannel channel) {
        channel.netOutBuffer.clear();
        channel.netOutBuffer.put((byte) 0);
        channel.netOutBuffer.flip();
    }


    private static void markOutboundEmpty(SecureNioChannel channel) {
        channel.netOutBuffer.clear();
        channel.netOutBuffer.flip();
    }


    private static boolean getNeedHandshakeWrap(SecureNioChannel channel) throws Exception {
        Field f = SecureNioChannel.class.getDeclaredField("needHandshakeWrap");
        f.setAccessible(true);
        return f.getBoolean(channel);
    }


    private static void assertMessage(String key, Throwable t) {
        String expected = sm.getString(key);
        Assert.assertNotNull("Missing message for key [" + key + "]", expected);
        Assert.assertTrue("Unexpected exception: " + t, t instanceof IOException);
        Assert.assertEquals(expected, t.getMessage());
    }


    private static void close(Closeable c) {
        if (c != null) {
            try {
                c.close();
            } catch (IOException ignore) {
                // Ignore
            }
        }
    }


    /**
     * An SSLEngine that consumes network input without producing any
     * application data and always reports NEED_WRAP, as the JSSE engine does
     * while it has post-handshake messages queued for the peer.
     */
    private static class NeedWrapSSLEngine extends SSLEngine {

        private final int bytesPerUnwrap;
        private int wrapCount = 0;

        /*
         * Consume all available network input on each unwrap.
         */
        NeedWrapSSLEngine() {
            this(0);
        }

        NeedWrapSSLEngine(int bytesPerUnwrap) {
            this.bytesPerUnwrap = bytesPerUnwrap;
        }

        int getWrapCount() {
            return wrapCount;
        }

        @Override
        public SSLEngineResult unwrap(ByteBuffer src, ByteBuffer[] dsts, int offset, int length) {
            int consumed = src.remaining();
            if (bytesPerUnwrap > 0 && consumed > bytesPerUnwrap) {
                consumed = bytesPerUnwrap;
            }
            src.position(src.position() + consumed);
            return new SSLEngineResult(Status.OK, HandshakeStatus.NEED_WRAP, consumed, 0);
        }

        @Override
        public SSLEngineResult wrap(ByteBuffer[] srcs, int offset, int length, ByteBuffer dst) {
            wrapCount++;
            int consumed = 0;
            for (int i = offset; i < offset + length; i++) {
                consumed += srcs[i].remaining();
                srcs[i].position(srcs[i].limit());
            }
            return new SSLEngineResult(Status.OK, HandshakeStatus.NOT_HANDSHAKING, consumed, 0);
        }

        @Override
        public Runnable getDelegatedTask() {
            return null;
        }

        @Override
        public void closeInbound() {
        }

        @Override
        public boolean isInboundDone() {
            return false;
        }

        @Override
        public void closeOutbound() {
        }

        @Override
        public boolean isOutboundDone() {
            return false;
        }

        @Override
        public String[] getSupportedCipherSuites() {
            return new String[0];
        }

        @Override
        public String[] getEnabledCipherSuites() {
            return new String[0];
        }

        @Override
        public void setEnabledCipherSuites(String[] suites) {
        }

        @Override
        public String[] getSupportedProtocols() {
            return new String[0];
        }

        @Override
        public String[] getEnabledProtocols() {
            return new String[0];
        }

        @Override
        public void setEnabledProtocols(String[] protocols) {
        }

        @Override
        public SSLSession getSession() {
            return null;
        }

        @Override
        public void beginHandshake() {
        }

        @Override
        public HandshakeStatus getHandshakeStatus() {
            return HandshakeStatus.NOT_HANDSHAKING;
        }

        @Override
        public void setUseClientMode(boolean mode) {
        }

        @Override
        public boolean getUseClientMode() {
            return false;
        }

        @Override
        public void setNeedClientAuth(boolean need) {
        }

        @Override
        public boolean getNeedClientAuth() {
            return false;
        }

        @Override
        public void setWantClientAuth(boolean want) {
        }

        @Override
        public boolean getWantClientAuth() {
            return false;
        }

        @Override
        public void setEnableSessionCreation(boolean flag) {
        }

        @Override
        public boolean getEnableSessionCreation() {
            return false;
        }
    }
}
