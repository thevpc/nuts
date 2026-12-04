if ( -f "$$SCRIPT_NUTS_ENV$$" ) source "$$SCRIPT_NUTS_ENV$$"
if ( $?PATH ) then
    # prepend once : this file may be sourced several times
    if ( ":${PATH}:" !~ *:${NUTS_WORKSPACE_BINDIR}:* ) setenv PATH "${NUTS_WORKSPACE_BINDIR}:${PATH}"
else
    setenv PATH "${NUTS_WORKSPACE_BINDIR}"
endif

