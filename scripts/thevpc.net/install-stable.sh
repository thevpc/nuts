#!/usr/bin/env bash
NUTS_VERSION=1.1.0

## Point the user's shell at a freshly generated launcher, idempotently.
## `--switch` was historically a "create workspace" option, so upgrading an
## existing workspace could leave ~/.bashrc pointing to an old launcher.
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
  java -jar nuts.jar --switch ---connection-timeout=30000 ---connection-read-timeout=30000 -Ny "$@"
  code=$?
  if [ "$code" -eq 0 ]; then break; fi
  if [ "$attempt" -eq 3 ]; then exit "$code"; fi
  echo "nuts bootstrap failed, retrying ($attempt/3)..." >&2
  sleep 2
done

## Ensure the default workspace's shell init is sourced. When a newer runtime
## is used, --switch has already done this and this is a no-op.
ensure_nuts_shell_init "$HOME/.local/share/nuts/bin/ws/default-workspace/id/net/thevpc/nuts/nuts/$NUTS_VERSION/inc/.nuts-init.bash"
exit 0
