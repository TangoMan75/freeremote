# FreeRemote Android build helpers.
#
#   make build           Build the debug APK and copy it to build/
#   make release         Build, copy and verify the signed release APK
#   make verify          Verify the packaged release APK
#   make local-properties Create local.properties from the Android SDK path
#   make install         Install the debug APK on the connected device
#   make install-release Install the release APK on the connected device
#   make check-keystore  Validate the release keystore and properties file
#   make keystore        Create a new release keystore and properties file
#   make help            Show this help

SHELL := /bin/bash
.ONESHELL:
.DEFAULT_GOAL := help

GRADLE ?= ./gradlew
ADB ?= adb

APP_ID := com.tangoman75.freeremote
APK_DIR ?= build
DEBUG_APK ?= $(APK_DIR)/$(APP_ID).apk
APK ?= $(APK_DIR)/$(APP_ID)-release.apk
GRADLE_APK_DIR := app/build/outputs/apk

KEYSTORE ?= freeremote-release.jks
KEYSTORE_PROPERTIES ?= keystore.properties
KEY_ALIAS ?= freeremote
KEY_SIZE ?= 2048
KEY_VALIDITY_DAYS ?= 10000
DNAME ?= CN=FreeRemote, OU=Mobile, O=tangoman75, C=US
ALLOW_DEBUG ?= 0

SDK_DIR ?= $(shell \
	if [ -n "$$ANDROID_HOME" ]; then echo "$$ANDROID_HOME"; \
	elif [ -n "$$ANDROID_SDK_ROOT" ]; then echo "$$ANDROID_SDK_ROOT"; \
	elif [ -f local.properties ]; then sed -n 's/^sdk\.dir=//p' local.properties; \
	fi)

APKSIGNER ?= $(shell \
	if command -v apksigner >/dev/null 2>&1; then command -v apksigner; \
	elif [ -n "$(SDK_DIR)" ]; then ls -1d "$(SDK_DIR)"/build-tools/*/apksigner 2>/dev/null | sort -V | tail -n 1; \
	fi)

.PHONY: help local-properties build release lint test clean install install-release keystore check-keystore verify

#--------------------------------------------------
# Alert Functions
#--------------------------------------------------

define _alert_primary
	@printf "${_EOL}${_ALERT_PRIMARY}%64s${_EOL}${_ALERT_PRIMARY} %-63s${_EOL}${_ALERT_PRIMARY}%64s${_EOL}\n" "" $(1) ""
endef

#--------------------------------------------------
# Colors
#--------------------------------------------------

_ALERT_PRIMARY   = \033[1;104;97m

_PRIMARY   = \033[97m
_SECONDARY = \033[94m
_SUCCESS   = \033[32m
_DANGER    = \033[31m
_WARNING   = \033[33m
_INFO      = \033[95m
_DEFAULT   = \033[0m
_EOL       = \033[0m\n

#--------------------------------------------------
# Help
#--------------------------------------------------

## Print this help
help:
	$(call _alert_primary, 'FreeRemote')

	@printf "${_WARNING}Infos${_EOL}"
	@printf "${_SUCCESS}  author:  ${_PRIMARY} %s${_EOL}" '"Matthias Morin" <mat@tangoman.io>'
	@printf "${_SUCCESS}  version: ${_PRIMARY} %s${_EOL}" '1.0'
	@printf "${_SUCCESS}  link:    ${_PRIMARY} %s${_EOL}" 'https://github.com/TangoMan75/freeremote'
	@printf "${_EOL}"

	@printf "${_WARNING}Description${_EOL}"
	@printf "${_PRIMARY}  %s${_EOL}\n" 'Build an ad-free Android remote for Android TV, legacy Freebox and Freebox Player devices, then copy and verify the packaged APK.'

	@printf "${_WARNING}Usage${_EOL}"
	@printf "${_PRIMARY}  make [command] `awk -F '?' '/^[ \t]+?[a-zA-Z0-9_-]+[ \t]+?\?=/{gsub(/[ \t]+/,"");printf"%s=[%s]\n",$$1,$$1}' ${MAKEFILE_LIST}|sort|uniq|tr '\n' ' '`${_EOL}\n"

	@printf "${_WARNING}Options${_EOL}"
	$(eval CONFIG:=$(shell awk -F '?' '/^[ \t]+?[a-zA-Z0-9_-]+[ \t]+?\?=/{gsub(/[ \t]+/,"");printf"$${_SUCCESS} %-16s$${_DEFAULT}$${_PRIMARY} $${_%s}$${_EOL}\n",$$1,$$1}' ${MAKEFILE_LIST}|sort|uniq))
	@printf " $(CONFIG)\n"

	@printf "${_WARNING}Commands${_EOL}"
	@awk '/^### /{printf"\n${_WARNING}%s${_EOL}",substr($$0,5)} \
	/^[a-zA-Z0-9_-]+:/{HELP="";if(match(PREV,/^## /))HELP=substr(PREV, 4); \
		printf "  ${_SUCCESS}%-16s${_DEFAULT} ${_PRIMARY}%s${_EOL}",substr($$1,0,index($$1,":")-1),HELP \
	}{PREV=$$0}' ${MAKEFILE_LIST}

## Create local.properties from ANDROID_HOME or ANDROID_SDK_ROOT
local-properties:
	@set -euo pipefail
	if [ -f local.properties ]; then
		printf 'local.properties already exists.\n'
		exit 0
	fi
	if [ -z "$(SDK_DIR)" ]; then
		printf 'Cannot create local.properties: set ANDROID_HOME or ANDROID_SDK_ROOT.\n' >&2
		exit 1
	fi
	printf 'sdk.dir=%s\n' "$(SDK_DIR)" > local.properties
	printf 'Created local.properties -> %s\n' "$(SDK_DIR)"

## Build the debug APK and copy it to build/
build: local-properties
	@set -euo pipefail
	$(GRADLE) assembleDebug
	mkdir -p "$(APK_DIR)"
	cp "$(GRADLE_APK_DIR)/debug/$(APP_ID).apk" "$(DEBUG_APK)"
	printf '\nDebug APK: %s\n' "$(DEBUG_APK)"

## Build the release APK, copy it to build/ and verify its signature
release: check-keystore local-properties
	@set -euo pipefail
	$(GRADLE) assembleRelease
	mkdir -p "$(APK_DIR)"
	cp "$(GRADLE_APK_DIR)/release/$(APP_ID).apk" "$(APK)"
	printf '\nRelease APK: %s\n' "$(APK)"
	$(MAKE) --no-print-directory verify

## Verify the packaged release APK
verify:
	@set -euo pipefail
	if [ ! -f "$(APK)" ]; then
		printf 'Missing %s. Run: make release\n' "$(APK)" >&2
		exit 1
	fi
	if [ -z "$(APKSIGNER)" ] || [ ! -x "$(APKSIGNER)" ]; then
		printf 'apksigner not found. Set ANDROID_HOME or APKSIGNER=/path/to/apksigner.\n' >&2
		exit 1
	fi

	REPORT="$$(mktemp)"
	trap 'rm -f "$$REPORT"' EXIT
	if ! "$(APKSIGNER)" verify --verbose --print-certs "$(APK)" > "$$REPORT"; then
		cat "$$REPORT"
		printf 'APK signature verification failed.\n' >&2
		exit 1
	fi
	cat "$$REPORT"

	if [ "$(ALLOW_DEBUG)" != "1" ] && grep -q 'CN=Android Debug' "$$REPORT"; then
		printf '\n%s is signed with the debug key.\n' "$(APK)" >&2
		printf 'Run "make keystore", then "make release" to sign with the release key.\n' >&2
		exit 1
	fi
	printf '\nSignature OK: %s\n' "$(APK)"

## Validate the release keystore and properties file
check-keystore:
	@set -euo pipefail
	if [ ! -f "$(KEYSTORE)" ]; then
		printf 'Missing %s. Run: make keystore\n' "$(KEYSTORE)" >&2
		exit 1
	fi
	if [ ! -f "$(KEYSTORE_PROPERTIES)" ]; then
		printf 'Missing %s. Run: make keystore\n' "$(KEYSTORE_PROPERTIES)" >&2
		exit 1
	fi

	STORE_FILE="$$(sed -n 's/^storeFile=//p' "$(KEYSTORE_PROPERTIES)" | head -n 1)"
	STORE_PASSWORD="$$(sed -n 's/^storePassword=//p' "$(KEYSTORE_PROPERTIES)" | head -n 1)"
	FILE_ALIAS="$$(sed -n 's/^keyAlias=//p' "$(KEYSTORE_PROPERTIES)" | head -n 1)"
	KEY_PASSWORD="$$(sed -n 's/^keyPassword=//p' "$(KEYSTORE_PROPERTIES)" | head -n 1)"
	if [ -z "$$STORE_FILE" ] || [ -z "$$STORE_PASSWORD" ] || \
		[ -z "$$FILE_ALIAS" ] || [ -z "$$KEY_PASSWORD" ]; then
		printf 'keystore.properties needs storeFile, storePassword, keyAlias and keyPassword.\n' >&2
		exit 1
	fi

	case "$$STORE_FILE" in
		/*) STORE_PATH="$$STORE_FILE" ;;
		*) STORE_PATH="$(CURDIR)/$$STORE_FILE" ;;
	esac
	if [ ! -f "$$STORE_PATH" ]; then
		printf 'Keystore not found: %s\n' "$$STORE_PATH" >&2
		exit 1
	fi
	if ! command -v keytool >/dev/null 2>&1; then
		printf 'keytool not found. Install JDK 17 or newer.\n' >&2
		exit 1
	fi

	KEYTOOL_STORE_PASSWORD="$$STORE_PASSWORD" \
	keytool -list -keystore "$$STORE_PATH" \
		-storepass:env KEYTOOL_STORE_PASSWORD -alias "$$FILE_ALIAS" >/dev/null
	KEYTOOL_STORE_PASSWORD="$$STORE_PASSWORD" \
	KEYTOOL_KEY_PASSWORD="$$KEY_PASSWORD" \
	keytool -certreq -keystore "$$STORE_PATH" -alias "$$FILE_ALIAS" \
		-storepass:env KEYTOOL_STORE_PASSWORD \
		-keypass:env KEYTOOL_KEY_PASSWORD >/dev/null

	printf 'Keystore OK: %s (alias %s)\n' "$$STORE_PATH" "$$FILE_ALIAS"

## Create the release keystore and keystore.properties
keystore:
	@set -euo pipefail
	if [ -e "$(KEYSTORE)" ] || [ -e "$(KEYSTORE_PROPERTIES)" ]; then
		printf 'Refusing to overwrite existing signing files:\n  %s\n  %s\n' \
			"$(KEYSTORE)" "$(KEYSTORE_PROPERTIES)" >&2
		printf 'Remove them manually if you really want a new signing identity.\n' >&2
		exit 1
	fi
	if ! command -v keytool >/dev/null 2>&1; then
		printf 'keytool not found. Install JDK 17 or newer.\n' >&2
		exit 1
	fi

	STORE_PASSWORD="$${STORE_PASSWORD:-}"
	KEY_PASSWORD="$${KEY_PASSWORD:-}"
	if [ -z "$$STORE_PASSWORD" ]; then
		if [ ! -t 0 ]; then
			printf 'No terminal for a password prompt. Set STORE_PASSWORD and KEY_PASSWORD.\n' >&2
			exit 1
		fi
		read -r -s -p 'Keystore password: ' STORE_PASSWORD
		printf '\n'
		read -r -s -p 'Confirm keystore password: ' STORE_PASSWORD_CONFIRM
		printf '\n'
		if [ "$$STORE_PASSWORD" != "$$STORE_PASSWORD_CONFIRM" ]; then
			printf 'Passwords do not match.\n' >&2
			exit 1
		fi
	fi
	if [ -z "$$KEY_PASSWORD" ]; then
		if [ -t 0 ]; then
			read -r -s -p 'Key password (Enter to reuse keystore password): ' KEY_PASSWORD
			printf '\n'
		fi
		[ -n "$$KEY_PASSWORD" ] || KEY_PASSWORD="$$STORE_PASSWORD"
	fi
	for secret in "$$STORE_PASSWORD" "$$KEY_PASSWORD"; do
		if [ -z "$$secret" ] || printf '%s' "$$secret" | grep -q '\\' || \
			printf '%s' "$$secret" | grep -qE '^[[:space:]]|[[:space:]]$$'; then
			printf 'Passwords must be non-empty, cannot contain backslashes,\n' >&2
			printf 'and cannot start or end with whitespace.\n' >&2
			exit 1
		fi
	done

	mkdir -p "$$(dirname "$(KEYSTORE)")" "$$(dirname "$(KEYSTORE_PROPERTIES)")"
	umask 077
	KEYTOOL_STORE_PASSWORD="$$STORE_PASSWORD" \
	KEYTOOL_KEY_PASSWORD="$$KEY_PASSWORD" \
	keytool -genkeypair -v \
		-keystore "$(KEYSTORE)" \
		-alias "$(KEY_ALIAS)" \
		-keyalg RSA \
		-keysize "$(KEY_SIZE)" \
		-validity "$(KEY_VALIDITY_DAYS)" \
		-dname "$(DNAME)" \
		-storepass:env KEYTOOL_STORE_PASSWORD \
		-keypass:env KEYTOOL_KEY_PASSWORD

	STORE_FILE_REL="$$(realpath --relative-to="$(CURDIR)" "$(KEYSTORE)")"
	{
		printf 'storeFile=%s\n' "$$STORE_FILE_REL"
		printf 'storePassword=%s\n' "$$STORE_PASSWORD"
		printf 'keyAlias=%s\n' "$(KEY_ALIAS)"
		printf 'keyPassword=%s\n' "$$KEY_PASSWORD"
	} > "$(KEYSTORE_PROPERTIES)"
	chmod 600 "$(KEYSTORE)" "$(KEYSTORE_PROPERTIES)"

	printf '\nCreated %s and %s.\n' "$(KEYSTORE)" "$(KEYSTORE_PROPERTIES)"
	printf 'Back up both files and the passwords. Losing them blocks future app updates.\n'

## Run Android Lint
lint: local-properties
	@set -euo pipefail
	$(GRADLE) lint

## Run unit tests
test: local-properties
	@set -euo pipefail
	$(GRADLE) test

## Install the debug APK on the connected device
install: build
	@set -euo pipefail
	$(ADB) install -r "$(DEBUG_APK)"

## Install the release APK on the connected device
install-release: release
	@set -euo pipefail
	$(ADB) install -r "$(APK)"

## Remove build outputs and copied APKs
clean:
	@set -euo pipefail
	$(GRADLE) clean
	rm -f "$(DEBUG_APK)" "$(APK)"
