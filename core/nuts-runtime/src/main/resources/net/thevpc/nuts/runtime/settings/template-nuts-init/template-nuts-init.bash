. "$$SCRIPT_NUTS_ENV$$"
# prepend once : this file may be sourced by several startup files (~/.profile, ~/.bashrc, ...)
case ":${PATH}:" in
  *":${NUTS_WORKSPACE_BINDIR}:"*) ;;
  *) PATH="${NUTS_WORKSPACE_BINDIR}${PATH:+:${PATH}}" ;;
esac
export PATH

# completion: interactive bash shells only
case "$-" in
  *i*) [ -n "$BASH_VERSION" ] && [ -f "$$SCRIPT_NUTS_COMPLETION$$" ] && . "$$SCRIPT_NUTS_COMPLETION$$" ;;
esac