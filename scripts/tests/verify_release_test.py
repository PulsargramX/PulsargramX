#!/usr/bin/env python3
"""Check release configuration parsing and signing without real credentials."""

import contextlib
import hashlib
import importlib.util
import io
import os
from pathlib import Path
import subprocess
import tempfile
import unittest
from unittest.mock import patch

SPEC = importlib.util.spec_from_file_location(
  "verify_release", Path(__file__).resolve().parents[1] / "verify-release.py"
)
VERIFY = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(VERIFY)


class PropertiesTest(unittest.TestCase):
  def test_java_escapes_separators_and_continuations(self):
    with tempfile.TemporaryDirectory() as directory:
      path = Path(directory) / "sample.properties"
      path.write_text(
        "  # ignored\n! ignored\n"
        "escaped\\ key\\:part : path\\ with\\ spaces\\\\suffix\n"
        "continued=first\\\n  second\\\n\t#literal\n"
        "tabs = one\\ttwo\\nthree\\rfour\\ffive\n"
        "equals\\=key=value=more\n"
        "unicode=\\u00e9\\uD83D\\uDE80 café\n"
        "duplicate=old\nduplicate new\n"
        "empty:\nunknown=\\q\neven=two\\\\\nlast=end\\",
        encoding="utf-8",
      )
      self.assertEqual(VERIFY.read_properties(path), {
        "escaped key:part": "path with spaces\\suffix",
        "continued": "firstsecond#literal",
        "tabs": "one\ttwo\nthree\rfour\ffive",
        "equals=key": "value=more",
        "unicode": "é🚀 café",
        "duplicate": "new",
        "empty": "",
        "unknown": "q",
        "even": "two\\",
        "last": "end",
      })

  def test_invalid_unicode_does_not_expose_property_value(self):
    with tempfile.TemporaryDirectory() as directory:
      path = Path(directory) / "invalid.properties"
      path.write_text("password=PRIVATE\\u12xz\n", encoding="utf-8")
      with self.assertRaises(ValueError) as error:
        VERIFY.read_properties(path)
      self.assertNotIn("PRIVATE", str(error.exception))


class SigningConfigTest(unittest.TestCase):
  def setUp(self):
    self.directory = tempfile.TemporaryDirectory()
    self.addCleanup(self.directory.cleanup)
    self.root = Path(self.directory.name)
    (self.root / "config").mkdir()
    (self.root / "local.properties").write_text(
      "sdk.dir=android\\ sdk\nkeystore.file=config/signing.properties\n", encoding="utf-8"
    )
    (self.root / "version.properties").write_text("version.build_tools=37.0.0\n")
    (self.root / "config/signing.properties").write_text(
      "keystore.file=release.jks\nkeystore.password=SECRET\nkey.alias=release\n"
    )
    (self.root / "release.jks").write_bytes(b"fake keystore")

  def test_certificate_file_ignores_stdout_and_keeps_password_in_environment(self):
    previous_password = os.environ.get("CLIENT_KEYSTORE_PASSWORD")
    def export(arguments, **options):
      Path(arguments[arguments.index("-file") + 1]).write_bytes(b"certificate DER")
      return subprocess.CompletedProcess(arguments, 0,
        stdout=b"[0.002s][warning][os,container] Cgroup memory controller path moved\n")
    with patch.object(VERIFY.subprocess, "run") as run:
      run.side_effect = export
      build_tools, certificate = VERIFY.local_signing_config(self.root)
      arguments, = run.call_args.args
      options = run.call_args.kwargs
      self.assertNotIn("SECRET", " ".join(arguments))
      self.assertIn("-storepass:env", arguments)
      self.assertEqual(options["env"]["CLIENT_KEYSTORE_PASSWORD"], "SECRET")
      self.assertEqual(options["cwd"], self.root)
      self.assertEqual(arguments[arguments.index("-keystore") + 1],
                       str(self.root / "release.jks"))
      self.assertEqual(build_tools, self.root / "android sdk/build-tools/37.0.0")
      self.assertEqual(certificate, hashlib.sha256(b"certificate DER").hexdigest())
      self.assertEqual(options["capture_output"], True)
      self.assertEqual(os.environ.get("CLIENT_KEYSTORE_PASSWORD"), previous_password)

  def test_missing_or_empty_certificate_file_is_rejected(self):
    for write_file in (False, True):
      def export(arguments, **options):
        if write_file:
          Path(arguments[arguments.index("-file") + 1]).write_bytes(b"")
        return subprocess.CompletedProcess(arguments, 0, stdout=b"unrelated output")
      with self.subTest(write_file=write_file), \
           patch.object(VERIFY.subprocess, "run", side_effect=export), \
           self.assertRaisesRegex(ValueError, "signing configuration|no certificate"):
        VERIFY.local_signing_config(self.root)

  def test_keytool_failure_hides_command_output(self):
    with patch.object(VERIFY.subprocess, "run") as run:
      run.side_effect = subprocess.CalledProcessError(
        1, ["keytool"], output=b"SECRET", stderr=b"SECRET"
      )
      with self.assertRaisesRegex(ValueError, "check signing configuration") as error:
        VERIFY.local_signing_config(self.root)
      self.assertNotIn("SECRET", str(error.exception))


class CommandLineTest(unittest.TestCase):
  def test_existing_ci_arguments_and_project_root_remain_supported(self):
    with tempfile.TemporaryDirectory() as directory:
      root = Path(directory)
      (root / "version.properties").write_text("version.app=1814\n")
      with patch.object(VERIFY, "signer", return_value="abc"), \
           patch.object(VERIFY, "manifest", return_value=("com.pulsargram.x", 1814001)), \
           patch.object(VERIFY, "verify_tdlib") as tdlib, \
           patch.object(VERIFY, "verify_profiles") as profiles, \
           patch.object(VERIFY, "local_signing_config") as local, \
           patch.object(VERIFY.subprocess, "run") as scan, \
           patch.dict(os.environ, {"RELEASE_DENYLIST": ""}), \
           contextlib.redirect_stdout(io.StringIO()):
        VERIFY.main(["release.apk", "--build-tools", "sdk/build-tools/37.0.0",
                     "--expected-certificate", "ABC", "--project-root", str(root),
                     "--expected-package", "com.pulsargram.x"])
        tdlib.assert_called_once_with(root, Path("release.apk"))
        profiles.assert_called_once_with(root, Path("release.apk"), "latestRelease")
        local.assert_not_called()
        scan.assert_not_called()

  def test_package_defaults_to_local_application_id_and_denylist_scans_the_apk(self):
    with tempfile.TemporaryDirectory() as directory:
      root = Path(directory)
      (root / "version.properties").write_text("version.app=1814\n")
      (root / "local.properties").write_text("app.id=org.example.other\n")
      with patch.object(VERIFY, "signer", return_value="abc"), \
           patch.object(VERIFY, "manifest", return_value=("com.pulsargram.x", 1814001)), \
           patch.object(VERIFY, "verify_tdlib"), patch.object(VERIFY, "verify_profiles"), \
           contextlib.redirect_stdout(io.StringIO()):
        arguments = ["release.apk", "--build-tools", "tools", "--expected-certificate", "abc",
                     "--project-root", str(root)]
        with self.assertRaisesRegex(ValueError, "expected package"):
          VERIFY.main(arguments)
        with patch.object(VERIFY, "label", return_value="Other"), \
             self.assertRaisesRegex(ValueError, "expected name"):
          VERIFY.main([*arguments, "--expected-package", "com.pulsargram.x",
                       "--expected-name", "Pulsargram X"])
        with patch.object(VERIFY.subprocess, "run") as scan, \
             patch.dict(os.environ, {"RELEASE_DENYLIST": "pattern"}):
          VERIFY.main([*arguments, "--expected-package", "com.pulsargram.x"])
        command = scan.call_args.args[0]
        self.assertTrue(command[1].endswith("scan-denylist.py"))
        self.assertEqual(command[command.index("--apk") + 1], "release.apk")

  def test_explicit_signing_arguments_are_still_required_without_local_flag(self):
    with contextlib.redirect_stderr(io.StringIO()), self.assertRaises(SystemExit) as error:
      VERIFY.main(["release.apk"])
    self.assertEqual(error.exception.code, 2)

  def test_local_flag_supplies_build_tools_and_certificate(self):
    with tempfile.TemporaryDirectory() as directory:
      root = Path(directory)
      (root / "version.properties").write_text("version.app=1814\n")
      tools = root / "sdk/build-tools/37.0.0"
      with patch.object(VERIFY, "local_signing_config", return_value=(tools, "abc")), \
           patch.object(VERIFY, "signer", return_value="abc") as signer, \
           patch.object(VERIFY, "manifest", return_value=("com.pulsargram.x", 1814001)), \
           patch.object(VERIFY, "verify_tdlib"), patch.object(VERIFY, "verify_profiles"), \
           patch.object(VERIFY.subprocess, "run"), \
           contextlib.redirect_stdout(io.StringIO()):
        VERIFY.main(["release.apk", "--project-root", str(root), "--local-signing-config",
                     "--expected-package", "com.pulsargram.x"])
        signer.assert_called_once_with(tools, Path("release.apk"))



class ReleaseProfilesTest(unittest.TestCase):
  def test_profiles_are_verified_for_each_sdk_variant(self):
    from zipfile import ZipFile
    for sdk in ("latest", "qrs", "nop"):
      with self.subTest(sdk=sdk), tempfile.TemporaryDirectory() as directory:
        root = Path(directory)
        variant = sdk + "Release"
        saved = root / f"app/src/{sdk}Release/generated/baselineProfiles"
        saved.mkdir(parents=True)
        intermediates = root / "app/build/intermediates"
        for kind, name in (("art", "baseline-prof.txt"), ("startup", "startup-prof.txt")):
          rule = "HLorg/thunderdog/challegram/MainActivity;"
          (saved / name).write_text(rule + "\n")
          merged = intermediates / f"merged_{kind}_profile/{variant}" / name
          merged.parent.mkdir(parents=True)
          merged.write_text(rule + "\n")
        apk = root / "release.apk"
        with ZipFile(apk, "w") as archive:
          for kind, name, magic in (("binary_art_profile", "baseline.prof", b"pro\0"),
                                   ("binary_art_profile_metadata", "baseline.profm", b"prm\0")):
            compiled = intermediates / kind / variant / name
            compiled.parent.mkdir(parents=True)
            compiled.write_bytes(magic + b"fixture")
            archive.writestr("assets/dexopt/" + name, compiled.read_bytes())
          for library in ("libtgxjni.so", "libtgcallsjni.so", "libtdjni.so",
                          "libleveldbjni.so", "libcryptox.so", "libsslx.so"):
            archive.writestr("lib/arm64-v8a/" + library, b"\x7fELFfixture")
        with contextlib.redirect_stdout(io.StringIO()):
          VERIFY.verify_profiles(root, apk, variant)
        merged.write_text("")
        with self.assertRaisesRegex(ValueError, "profile is missing"):
          VERIFY.verify_profiles(root, apk, variant)


if __name__ == "__main__":
  unittest.main()
