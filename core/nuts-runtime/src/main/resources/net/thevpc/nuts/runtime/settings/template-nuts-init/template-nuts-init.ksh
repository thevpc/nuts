. "$$SCRIPT_NUTS_ENV$$"
# prepend once : this file may be sourced by several startup files (~/.profile, ~/.bashrc, ...)
case ":${PATH}:" in
  *":${NUTS_WORKSPACE_BINDIR}:"*) ;;
  *) PATH="${NUTS_WORKSPACE_BINDIR}${PATH:+:${PATH}}" ;;
esac
export PATH

