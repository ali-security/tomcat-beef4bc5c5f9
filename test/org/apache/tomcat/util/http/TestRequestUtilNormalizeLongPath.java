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
package org.apache.tomcat.util.http;

import org.junit.Assert;
import org.junit.Test;

/**
 * Normalization of long paths must be linear in the length of the path.
 */
public class TestRequestUtilNormalizeLongPath {

    private static final int COUNT = 200000;


    @Test(timeout = 30000)
    public void testManySlashes() {
        StringBuilder sb = new StringBuilder("/a");
        for (int i = 0; i < COUNT; i++) {
            sb.append('/');
        }
        sb.append('b');
        Assert.assertEquals("/a/b", RequestUtil.normalize(sb.toString()));
    }


    @Test(timeout = 30000)
    public void testManyDotSegments() {
        StringBuilder sb = new StringBuilder("/a");
        for (int i = 0; i < COUNT; i++) {
            sb.append("/.");
        }
        sb.append("/b");
        Assert.assertEquals("/a/b", RequestUtil.normalize(sb.toString()));
    }


    @Test(timeout = 30000)
    public void testManyDotDotSegments() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < COUNT; i++) {
            sb.append("/a");
        }
        for (int i = 0; i < COUNT; i++) {
            sb.append("/..");
        }
        sb.append("/b");
        Assert.assertEquals("/b", RequestUtil.normalize(sb.toString()));
    }


    @Test
    public void testMixed() {
        Assert.assertEquals("/a/c/", RequestUtil.normalize("/a//b/.//..//c/./"));
        Assert.assertEquals("/c", RequestUtil.normalize("a/b/../../c"));
        Assert.assertNull(RequestUtil.normalize("/a/b/../../../c"));
        Assert.assertEquals("/a/b/", RequestUtil.normalize("/a/b//"));
    }
}
