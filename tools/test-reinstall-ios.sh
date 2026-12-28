#!/bin/zsh
# Run only the signing decision function, with fake builds and no account or device access.
set -eu
source <(sed -n '/^network_refused()/,/^}$/p' "${0:A:h}/reinstall-ios.sh")
LOG=/dev/null
log() { :; }
fail() { exit 1; }
restore_profiles() { restored=1; }
build() {
  calls+=("$1")
  case "$1" in
    comm) out=$first ;;
    plain) out=$second ;;
    cached) (( restored )) || exit 2; out=ok ;;
  esac
  [[ "$out" == ok ]]
}
check() (
  first=$1 second=$2 left=$3 restored=0
  calls=()
  sign_app
  [[ "${(j:,:)calls}" == "$4" ]]
)
check ok unused 0 comm
check entitlement ok 0 comm,plain
check 'Unable to log in' unused 6 comm,cached
check entitlement 'Communication with Apple failed' 2 comm,plain,cached
if check 'Unable to log in' unused 0 comm,cached; then exit 1; fi
if check entitlement 'View.swift:403: compiler error' 3 comm,plain,cached; then exit 1; fi
print "Installer fallback checks passed"
