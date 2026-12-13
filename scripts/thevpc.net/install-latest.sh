#!/usr/bin/env bash
NUTS_VERSION=1.2.0

## Point the user's shell at a freshly generated launcher, idempotently.
## `--switch` was historically a "create workspace" option, so upgrading an
## existing workspace could leave ~/.bashrc pointing to an old (soon deleted)
## launcher. Do it here as well so the shell integration survives upgrades
## even when an older runtime performs the bootstrap.
ensure_nuts_shell_init() {
  nuts_init="$1"
  [ -f "$nuts_init" ] || return 0
  case "$(basename "${SHELL:-bash}")" in
    zsh) rc_file="$HOME/.zshrc" ;;
    ksh) rc_file="$HOME/.kshrc" ;;
    fish) return 0 ;; # fish uses different syntax; NDI handles it
    sh) rc_file="$HOME/.profile" ;;
    *) rc_file="$HOME/.bashrc" ;;
  esac
  [ -f "$rc_file" ] || return 0
  if grep -Fq "_NUTS_INIT=\"$nuts_init\"" "$rc_file"; then
    return 0
  fi
  [ -w "$rc_file" ] || return 0
  # drop the previous NUTS section (if any) so upgrades do not accumulate
  # references to launchers that are about to be deleted
  tmp="$rc_file.nuts.$$"
  grep -v -E '^[[:space:]]*_NUTS_INIT=|^# net\.thevpc\.nuts configuration[[:space:]]*$' "$rc_file" > "$tmp" \
    && cat "$tmp" > "$rc_file"
  rm -f "$tmp"
  printf '\n# net.thevpc.nuts configuration\n_NUTS_INIT="%s"; [ -f "$_NUTS_INIT" ] && . "$_NUTS_INIT"\n' "$nuts_init" >> "$rc_file"
}

## using -N option (newer) to force existing nuts installations to redownload packages
curl -fsSL --retry 3 --retry-delay 2 https://maven.thevpc.net/net/thevpc/nuts/nuts-app/${NUTS_VERSION}/nuts-app-${NUTS_VERSION}.jar -o nuts.jar || exit 1
## force a fresh runtime/API download even if the cached jar looks fresh
if [ -d "$HOME/.local/share/nuts" ]; then
  find "$HOME/.local/share/nuts" -type f \
    \( -name "nuts-runtime-${NUTS_VERSION}.*.jar" -o -name "nuts-${NUTS_VERSION}.jar" \) \
    -delete 2>/dev/null || true
fi
for attempt in 1 2 3; do
  java -jar nuts.jar --local-maven=false --switch ---connection-timeout=30000 ---connection-read-timeout=30000 -Ny "$@"
  code=$?
  if [ "$code" -eq 0 ]; then break; fi
  if [ "$attempt" -eq 3 ]; then exit "$code"; fi
  echo "nuts bootstrap failed, retrying ($attempt/3)..." >&2
  sleep 2
done

NUTS_BIN_ROOT="$HOME/.local/share/nuts/bin/ws"

## Ensure the default workspace's shell init is sourced. When the new runtime
## is used, --switch has already done this and this is a no-op.
ensure_nuts_shell_init "$NUTS_BIN_ROOT/default-workspace/id/net/thevpc/nuts/nuts/$NUTS_VERSION/inc/.nuts-init.bash"

## remove launchers and shortcuts left by older installations, but never
## delete a version whose replacement was not generated for that workspace
for nutsRoot in "$NUTS_BIN_ROOT"/*/id/net/thevpc/nuts/nuts; do
  [ -d "$nutsRoot" ] || continue
  if [ ! -f "$nutsRoot/$NUTS_VERSION/inc/.nuts-init.bash" ]; then
    echo "warning: nuts $NUTS_VERSION launcher was not generated in $nutsRoot; keeping previous launchers" >&2
    continue
  fi
  for d in "$nutsRoot"/*; do
    [ -d "$d" ] || continue
    v=$(basename "$d")
    [ "$v" = "$NUTS_VERSION" ] && continue
    case "$v" in
      [0-9]*)
        for f in "$HOME/.local/share/applications"/*"$v"* "$HOME/.config/menus/applications-merged"/*"$v"*; do
          [ -f "$f" ] || continue
          case "$(basename "$f")" in
            *[Nn]uts*) rm -f "$f" ;;
          esac
        done
        rm -rf "$d"
        ;;
    esac
  done
done
exit 0
