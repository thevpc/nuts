package net.thevpc.nuts.core.test;

import net.thevpc.nuts.runtime.standalone.net.DefaultNConnectionStringBuilder;
import net.thevpc.nuts.net.NConnectionStringBuilder;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

public class ConnectionStringTest {

    @Test
    public void test01() {
        NConnectionStringBuilder test = DefaultNConnectionStringBuilder.of("test").get();
        Assertions.assertEquals(
                new DefaultNConnectionStringBuilder()
                        .path("/test")
                ,
                test
        );
        Assertions.assertEquals(
                "/test", test.toString()
        );
    }

    @Test
    public void test02() {
        NConnectionStringBuilder test = DefaultNConnectionStringBuilder.of("ssh://user:password@server:1234/folder/file").get();
        Assertions.assertEquals(
                new DefaultNConnectionStringBuilder()
                        .protocol("ssh")
                        .userName("user")
                        .password("password")
                        .host("server")
                        .port("1234")
                        .path("/folder/file")
                ,
                test
        );
        Assertions.assertEquals(
                "ssh://user:password@server:1234/folder/file", test.toString()
        );
    }

    @Test
    public void test03() {
        NConnectionStringBuilder test = DefaultNConnectionStringBuilder.of("ssh://user@server:1234/folder/file").get();
        Assertions.assertEquals(
                new DefaultNConnectionStringBuilder()
                        .protocol("ssh")
                        .userName("user")
                        .host("server")
                        .port("1234")
                        .path("/folder/file")
                ,
                test
        );
        Assertions.assertEquals(
                "ssh://user@server:1234/folder/file", test.toString()
        );
    }

    @Test
    public void test04() {
        NConnectionStringBuilder test = DefaultNConnectionStringBuilder.of("ssh://user@server/folder/file").get();
        Assertions.assertEquals(
                new DefaultNConnectionStringBuilder()
                        .protocol("ssh")
                        .userName("user")
                        .host("server")
                        .path("/folder/file")
                ,
                test
        );
        Assertions.assertEquals(
                "ssh://user@server/folder/file", test.toString()
        );
    }

    @Test
    public void test05() {
        NConnectionStringBuilder test = DefaultNConnectionStringBuilder.of("ssh://server/folder/file").get();
        Assertions.assertEquals(
                new DefaultNConnectionStringBuilder()
                        .protocol("ssh")
                        .host("server")
                        .path("/folder/file")
                ,
                test
        );
        Assertions.assertEquals(
                "ssh://server/folder/file", test.toString()
        );
    }

    @Test
    public void test08() {
        NConnectionStringBuilder test = DefaultNConnectionStringBuilder.of("ssh://me:ok@192.168.1.89").get();
        Assertions.assertEquals(
                new DefaultNConnectionStringBuilder()
                        .protocol("ssh")
                        .userName("me")
                        .password("ok")
                        .host("192.168.1.89")
                ,
                test
        );
        Assertions.assertEquals(
                "ssh://me:ok@192.168.1.89", test.toString()
        );
    }

    @Test
    public void test06() {
        NConnectionStringBuilder test = DefaultNConnectionStringBuilder.of("ssh://server").get();
        Assertions.assertEquals(
                new DefaultNConnectionStringBuilder()
                        .protocol("ssh")
                        .host("server")
                ,
                test
        );
        Assertions.assertEquals(
                "ssh://server", test.toString()
        );
    }

    @Test
    public void test07() {
        NConnectionStringBuilder test = DefaultNConnectionStringBuilder.of("file:/folder/file").get();
        Assertions.assertEquals(
                new DefaultNConnectionStringBuilder()
                        .protocol("file")
                        .path("/folder/file")
                ,
                test
        );
        Assertions.assertEquals(
                "file:/folder/file", test.toString()
        );
    }




    @Test
    public void test09_queryParamsWithoutPath() {
        NConnectionStringBuilder direct = DefaultNConnectionStringBuilder.of("ssh://localhost?bin=true").get();
        Assertions.assertEquals("ssh", direct.protocol());
        Assertions.assertEquals("localhost", direct.host());
        Assertions.assertEquals("true", direct.getQueryParam("bin").get());
        NConnectionStringBuilder withSlash = DefaultNConnectionStringBuilder.of("ssh://localhost/?bin=true").get();
        Assertions.assertEquals("localhost", withSlash.host());
        Assertions.assertEquals("true", withSlash.getQueryParam("bin").get());
        NConnectionStringBuilder withPath = DefaultNConnectionStringBuilder.of("ssh://user@host:2222/folder/file?portable=false").get();
        Assertions.assertEquals("user", withPath.userName());
        Assertions.assertEquals("host", withPath.host());
        Assertions.assertEquals("2222", withPath.port());
        Assertions.assertEquals("/folder/file", withPath.path());
        Assertions.assertEquals("false", withPath.getQueryParam("portable").get());
    }
}
