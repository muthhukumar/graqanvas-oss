PUBLISHER ?= $(HOME)/workspace/apk release manager/.venv/bin/apk-publisher

.PHONY: emu install test apk release publish

emu:              ## Boot the shared emulator if it is not running
	$(HOME)/workspace/scripts/emu boot

install:          ## Install a debug build
	./gradlew :app:installDebug -PnoBump

test:             ## Unit tests (domain logic, layout, export, camera)
	./gradlew :app:testDebugUnitTest -PnoBump

apk:              ## Debug APK
	./gradlew :app:assembleDebug -PnoBump

release:          ## Signed release APK (bumps version.properties)
	./gradlew :app:assembleRelease

publish:          ## Build and upload to the Sefira server on :8095 (install via Sefira, Releases)
	"$(PUBLISHER)" build-and-publish --release-notes "$(NOTES)"
