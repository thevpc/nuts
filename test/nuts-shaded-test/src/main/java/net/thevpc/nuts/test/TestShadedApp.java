package net.thevpc.nuts.test;

import net.thevpc.nuts.app.NApplication;
import net.thevpc.nuts.app.NApplicationHandler;
import net.thevpc.nuts.io.NMemoryPrintStream;
import net.thevpc.nuts.io.NPrintStream;
import net.thevpc.nuts.io.NTerminalMode;


/**
 * this is precious when using obfuscators!
 */
public class TestShadedApp implements NApplicationHandler {
    public static void main(String[] args) {
        NApplication.builder(args).instance(new TestShadedApp()).fatalErrors().run();
    }

    @Override
    public void run() {
        NMemoryPrintStream t = NPrintStream.ofMem(NTerminalMode.FORMATTED);
//        session.out().println("##{pale:2024-03-23 21:42:32.980}##\u001E ##{pale:FINEST}##\u001E ##{option:READ   }##\u001E : resolve NConfigs                                 to  ```underlined ##{option:session}##\u001E``` net.thevpc.nuts.runtime.standalone.workspace.config.DefaultNConfigs");
    }
}
