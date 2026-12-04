package net.thevpc.nuts.runtime.standalone.xtra.shell;

public class FishNShellHelper extends PosixNShellHelper {
    public static final NShellHelper FISH=new FishNShellHelper();
    public static final ReplaceString SHEBAN_SH = new ReplaceString("#!/bin/fish", "#!.*");
    public ReplaceString getShebanSh() {
        return SHEBAN_SH;
    }

    @Override
    public String getSysRcName() {
        return ".config/fish/config.fish";
    }

    @Override
    public String getExportCommand(String[] names) {
        return "export " + String.join(" ", names);
    }

    @Override
    public String getSetVarCommand(String name, String value) {
        return "set -gx " + name + " " + dblQte(value);
    }

    @Override
    public String getSetVarStaticCommand(String name, String value) {
        return "set -gx " + name + " " + smpQte(value);
    }

    /**
     * fish does not understand the posix "x=...; [ -f x ] &amp;&amp; . x" form.
     */
    @Override
    public String getCallScriptCommand(String VAR_NAME, String path, String... args) {
        String qp = dblQte(path);
        String argsString = java.util.Arrays.stream(args).map(this::dblQte).collect(java.util.stream.Collectors.joining(" "));
        return "test -f " + qp + "; and source " + qp + (argsString.isEmpty() ? "" : " " + argsString);
    }

    @Override
    public String varRef(String v) {
        return "$" + v;
    }

}
