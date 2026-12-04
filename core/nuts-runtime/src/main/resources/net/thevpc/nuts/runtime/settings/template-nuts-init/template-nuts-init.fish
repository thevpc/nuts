. "$$SCRIPT_NUTS_ENV$$"
# PATH is a list in fish : prepend the folder as a new element, once
if not contains -- "$NUTS_WORKSPACE_BINDIR" $PATH
    set -gx PATH "$NUTS_WORKSPACE_BINDIR" $PATH
end

# completion: interactive fish shells only
if status is-interactive; and test -f "$$SCRIPT_NUTS_COMPLETION$$"
    source "$$SCRIPT_NUTS_COMPLETION$$"
end
