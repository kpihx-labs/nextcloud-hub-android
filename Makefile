SHELL := /bin/bash
.DEFAULT_GOAL := help

# User-space toolchain (no root privileges required).
JAVA_HOME ?= $(HOME)/.local/share/jdk/jdk-21
ANDROID_HOME ?= $(HOME)/.local/share/android-sdk
ANDROID_SDK_ROOT ?= $(ANDROID_HOME)
export JAVA_HOME
export ANDROID_HOME
export ANDROID_SDK_ROOT

GRADLEW := ./gradlew
KEYSTORE_DIR := keystore
KEYSTORE := $(KEYSTORE_DIR)/release.jks
KEYSTORE_PROPS := keystore.properties
APK := app/build/outputs/apk/release/app-release.apk
KEY_ALIAS ?= nextcloudhub
VALIDITY_DAYS ?= 10000

.PHONY: help env keystore fingerprint test assemble-release build verify clean

help: ## Show available targets
	@grep -E '^[a-zA-Z_-]+:.*?## ' $(MAKEFILE_LIST) | awk 'BEGIN {FS = ":.*?## "}; {printf "  %-18s %s\n", $$1, $$2}'

env: ## Check the local JDK and Android SDK toolchain
	@test -x "$(JAVA_HOME)/bin/java" || { echo "ERROR: JDK 21 not found at $(JAVA_HOME)"; exit 1; }
	@test -d "$(ANDROID_HOME)/platforms/android-36" || { echo "ERROR: Android platform 36 not found in $(ANDROID_HOME)"; exit 1; }
	@test -x "$(ANDROID_HOME)/build-tools/36.0.0/apksigner" || { echo "ERROR: build-tools 36.0.0 not found in $(ANDROID_HOME)"; exit 1; }
	@echo "Toolchain OK: $$($(JAVA_HOME)/bin/java -version 2>&1 | head -n 1)"
	@echo "Android SDK:  $(ANDROID_HOME)"

keystore: $(KEYSTORE) $(KEYSTORE_PROPS) ## Generate a persistent local release keystore (gitignored)

$(KEYSTORE):
	@mkdir -p $(KEYSTORE_DIR)
	@chmod 700 $(KEYSTORE_DIR)
	@STORE_PASS=$$(python3 -c 'import secrets; print(secrets.token_hex(24))'); \
	$(JAVA_HOME)/bin/keytool -genkeypair -v \
		-keystore "$(KEYSTORE)" \
		-storetype PKCS12 \
		-alias "$(KEY_ALIAS)" \
		-keyalg RSA -keysize 4096 -sigalg SHA256withRSA \
		-validity $(VALIDITY_DAYS) \
		-dname "CN=Nextcloud Hub, OU=Mobile, O=Nextcloud Hub, L=Unknown, ST=Unknown, C=US" \
		-storepass "$$STORE_PASS" -keypass "$$STORE_PASS" >/dev/null; \
	printf 'storeFile=%s\nstorePassword=%s\nkeyAlias=%s\nkeyPassword=%s\n' \
		"$(KEYSTORE)" "$$STORE_PASS" "$(KEY_ALIAS)" "$$STORE_PASS" > "$(KEYSTORE_PROPS)"; \
	chmod 600 "$(KEYSTORE)" "$(KEYSTORE_PROPS)"; \
	echo "Generated $(KEYSTORE) and $(KEYSTORE_PROPS)"; \
	$(MAKE) --no-print-directory fingerprint

$(KEYSTORE_PROPS): $(KEYSTORE)

fingerprint: ## Print the SHA-256 certificate fingerprint of the release keystore
	@$(JAVA_HOME)/bin/keytool -list -v -keystore "$(KEYSTORE)" \
		-alias "$(KEY_ALIAS)" \
		-storepass "$$(awk -F= '/^storePassword=/{print $$2}' $(KEYSTORE_PROPS))" \
		| grep -i 'SHA256:'

test: env ## Run Gradle JVM unit tests
	$(GRADLEW) testDebugUnitTest

assemble-release: env keystore ## Build the signed release APK
	$(GRADLEW) assembleRelease

build: test assemble-release ## Run unit tests and build the signed release APK
	@echo "Signed release APK: $(APK)"

verify: ## Verify the release APK signature and print its signing certificate
	@$(ANDROID_HOME)/build-tools/36.0.0/apksigner verify --verbose --print-certs "$(APK)"
	@echo "--- Keystore fingerprint ---"
	@$(MAKE) --no-print-directory fingerprint

clean: ## Clean Gradle build outputs
	$(GRADLEW) clean
