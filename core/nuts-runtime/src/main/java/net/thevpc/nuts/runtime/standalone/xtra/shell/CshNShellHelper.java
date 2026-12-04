package net.thevpc.nuts.runtime.standalone.xtra.shell;

public class CshNShellHelper extends PosixNShellHelper {
    public static final NShellHelper CSH=new CshNShellHelper();
    public static final ReplaceString SHEBAN_SH = new ReplaceString("#!/bin/csh", "#!.*");
    public CshNShellHelper() {
    }
    public ReplaceString getShebanSh() {
        return SHEBAN_SH;
    }

    public String getSysRcName() {
        return ".cshrc";
    }

    /**
     * csh does not understand the posix "[ -f x ] &amp;&amp; . x" form.
     */
    @Override
    public String getCallScriptCommand(String VAR_NAME, String path, String... args) {
        String qp = dblQte(path);
        String argsString = java.util.Arrays.stream(args).map(this::dblQte).collect(java.util.stream.Collectors.joining(" "));
        return "if ( -f " + qp + " ) source " + qp + (argsString.isEmpty() ? "" : " " + argsString);
    }
}
