"""Trust-boundary checks; no real API calls, signing keys or published assets."""
import argparse
import hashlib
import json
import io
from contextlib import redirect_stdout
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
from urllib.error import HTTPError
import zipfile

import github_release as release


class ReleaseChecks(unittest.TestCase):
    def test_tag_release_scope_preserves_full_release_and_rejects_bad_selectors(self):
        for body, platform in [('', 'all'), ('Previous release notes', 'all'), ('platform=macos', 'macos'),
                               ('platform=windows', None), ('platform=macos\nplatform=macos', None)]:
            with self.subTest(body=body), patch.object(release, 'git',
                    side_effect=['tag', 'a'*40, 'b'*40+'\0build=149\0'+body]):
                if platform:
                    self.assertEqual(release.client_tag_identity('v0.3.19', 'a'*40),
                        dict(version='0.3.19', build=149, platform=platform, tag_object='b'*40))
                else:
                    with self.assertRaisesRegex(ValueError, 'tag body'):
                        release.client_tag_identity('v0.3.19', 'a'*40)
        with patch.object(release, 'git', return_value='commit'):
            with self.assertRaisesRegex(ValueError, 'annotated tag'):
                release.client_tag_identity('v0.3.19', 'a'*40)

    def test_remote_tag_must_have_the_annotation_pinned_by_identity(self):
        with patch.dict('os.environ', GH_TOKEN='fixture'):
            api = release.GitHub('example/repo')
        remote_tag = {'object': {'type': 'tag', 'sha': 'b'*40}}
        with patch.object(api, 'request', side_effect=[remote_tag, {'object': {'type': 'commit', 'sha': 'a'*40}}]):
            api.require_tag('v0.3.19', 'a'*40, 'b'*40)
        with patch.object(api, 'request', return_value=remote_tag) as request:
            with self.assertRaisesRegex(ValueError, 'annotation or identity changed'):
                api.require_tag('v0.3.19', 'a'*40, 'c'*40)
            request.assert_called_once()

    def test_stage_waits_for_new_run_instead_of_reusing_failed_history(self):
        with tempfile.TemporaryDirectory() as root:
            directory = Path(root)
            for name in release.expected_names('0.3.7', 137):
                (directory/name).write_bytes(b'fixture')
            release.write_json(directory/'artifact-manifest.json', dict(version='0.3.7', build_number=137,
                source_revision='a'*40, core_revision='e'*40,
                artifacts=[dict(type='apk', path='artifacts/release/0.3.7-137/TermLink-Android-0.3.7-137.apk'),
                           dict(type='setup', path='artifacts/release/0.3.7-137/TermLink-Setup-0.3.7.137-x64.exe')]))
            notes = directory/'notes.md'
            notes.write_text('fixture release notes')
            args = argparse.Namespace(directory=directory, notes=notes)
            api = unittest.mock.Mock()
            polls = 0
            def request(path, method='GET', value=None):
                nonlocal polls
                if path.startswith('/actions/workflows/github-release.yml/runs?'):
                    polls += 1
                    title = 'Verify release 12 '+release.sha256(directory/'github-release.json')
                    old = dict(id=17, display_title=title, status='completed', conclusion='failure')
                    if polls < 3:
                        return dict(workflow_runs=[old])
                    return dict(workflow_runs=[dict(id=18, display_title=title, status='completed', conclusion='success'), old])
                if path == '/releases?per_page=100':
                    return [dict(id=12, tag_name='v0.3.7', target_commitish='a'*40, draft=True, body=notes.read_text())]
                if path == '/releases/12/assets?per_page=100':
                    return [dict(name=name, size=(directory/name).stat().st_size, digest='sha256:'+release.sha256(directory/name))
                            for name in release.expected_names('0.3.7', 137) | {'github-release.json'}]
                if path.endswith('/dispatches'):
                    return None
                self.fail('Unexpected API operation: '+path)
            api.request.side_effect = request
            with patch.object(release, 'git', side_effect=lambda *args: '' if args[0] == 'status' else 'a'*40), \
                    patch.object(release, 'validate_bundle'), patch.object(release.time, 'sleep') as sleep, \
                    patch.object(release, 'publish') as publish, redirect_stdout(io.StringIO()):
                release.stage(args, api)
            sleep.assert_called_once_with(10)
            self.assertEqual(args.verification_run, 18)
            publish.assert_called_once_with(args, api)

    def test_publish_retains_identity_when_api_defaults_omitted_fields(self):
        with tempfile.TemporaryDirectory() as root:
            directory = Path(root)
            release.write_json(directory/'ci-verification.json', dict(verified=True,
                source_revision='a'*40, version='0.3.6', build_number=136))
            args = argparse.Namespace(directory=directory, revision='a'*40,
                                      metadata_sha256='b'*64, release_id=12, verify_only=False, verification_run=34)
            api = unittest.mock.Mock()
            def request(path, method='GET', value=None):
                if path == '/actions/runs/34':
                    return dict(status='completed', conclusion='success', path='.github/workflows/github-release.yml',
                        event='workflow_dispatch', head_branch='main', display_title='Verify release 12 '+'b'*64)
                if path.endswith('/assets?per_page=100'):
                    return [dict(name='github-release.json', state='uploaded', digest='sha256:'+'b'*64)]
                if method == 'PATCH':
                    tag = value.get('tag_name', 'untagged')
                    return dict(draft=False, prerelease=False, tag_name=tag,
                        target_commitish=value.get('target_commitish', 'main'),
                        html_url='https://github.com/example/repo/releases/tag/'+tag)
                return dict(draft=True, tag_name='v0.3.6', target_commitish='a'*40)
            api.request.side_effect = request
            with patch.object(release, 'validate_bundle', return_value=dict(version='0.3.6', build_number=136, files=[])):
                output = io.StringIO()
                with redirect_stdout(output):
                    release.publish(args, api)
            self.assertTrue(json.loads(output.getvalue())['url'].endswith('/v0.3.6'))
            api.request.reset_mock()
            api.request.side_effect = lambda *args, **kwargs: dict(status='completed', conclusion='success',
                path='.github/workflows/github-release.yml', event='workflow_dispatch', head_branch='main',
                display_title='Verify release 12 '+'c'*64)
            with patch.object(release, 'validate_bundle', return_value=dict(version='0.3.6', build_number=136, files=[])):
                with self.assertRaises(ValueError):
                    release.publish(args, api)
            self.assertEqual(api.request.call_count, 1)

    def test_macos_only_release_preserves_the_existing_latest_release(self):
        api = unittest.mock.Mock()
        tag, revision, digest = 'v0.3.19', 'a'*40, 'b'*64
        api.request.side_effect = [
            dict(draft=True, tag_name=tag, target_commitish=revision),
            [dict(name='github-release.json', state='uploaded', digest='sha256:'+digest)],
            dict(draft=False, prerelease=False, tag_name=tag, target_commitish=revision,
                 html_url='https://github.com/example/repo/releases/tag/'+tag),
        ]
        metadata = dict(version='0.3.19', build_number=149, artifact_types=['macos-zip'], files=[])
        with redirect_stdout(io.StringIO()):
            release.publish_bundle(api, metadata, revision, 12, digest)
        self.assertEqual(api.request.call_args.args[2]['make_latest'], 'false')

    def test_release_filenames_reject_path_traversal_and_invalid_build(self):
        for version, build in [('../escape', 136), ('0.3.6', True), ('0.3.6', 65536)]:
            with self.assertRaises(ValueError):
                release.expected_names(version, build)

    def test_android_only_artifact_contract_is_allowed_and_strict(self):
        manifest = {
            'artifacts': [
                {'type': 'apk', 'path': 'artifacts/release/0.3.7-137/TermLink-Android-0.3.7-137.apk'},
            ],
        }
        self.assertEqual(release.artifact_types_from_manifest(manifest), frozenset({'apk'}))
        names = release.expected_names('0.3.7', 137, {'apk'})
        self.assertIn('TermLink-Android-0.3.7-137.apk', names)
        self.assertNotIn('TermLink-Setup-0.3.7.137-x64.exe', names)
        for invalid in [
            {'artifacts': []},
            {'artifacts': [{'type': 'setup'}]},
            {'artifacts': [{'type': 'apk'}, {'type': 'apk'}]},
            {'artifacts': [{'type': 'apk'}, {'type': 'msix'}]},
        ]:
            with self.assertRaises(ValueError):
                release.artifact_types_from_manifest(invalid)

    def test_android_only_expected_names_reject_unknown_or_duplicate_types(self):
        for artifact_types in ({'apk', 'msix'}, ['apk', 'apk'], set()):
            with self.assertRaises(ValueError):
                release.expected_names('0.3.7', 137, artifact_types)

    def test_macos_asset_names_are_fixed_to_both_rids_and_evidence(self):
        self.assertEqual(release.macos_asset_names('0.3.19', 149), {
            'TermLink-macOS-0.3.19-149-osx-arm64.zip',
            'TermLink-macOS-0.3.19-149-osx-x64.zip',
            'macos-osx-arm64-verification.json',
            'macos-osx-x64-verification.json',
        })

    def test_macos_evidence_binds_self_signed_zip_and_rejects_changed_digest(self):
        with tempfile.TemporaryDirectory() as root:
            directory = Path(root)
            filename = 'TermLink-macOS-0.3.19-149-osx-arm64.zip'
            artifact = directory/filename
            artifact.write_bytes(b'self-signed macOS fixture')
            evidence = {
                'schema_version': 1, 'verified': True, 'notarized': False,
                'source_revision': 'a'*40, 'core_revision': 'b'*40,
                'version': '0.3.19', 'build_number': 149, 'rid': 'osx-arm64',
                'filename': filename, 'size': artifact.stat().st_size,
                'sha256': release.sha256(artifact), 'signer_sha1': 'c'*40,
            }
            release.write_json(directory/'macos-osx-arm64-verification.json', evidence)
            release.validate_macos_evidence(directory, '0.3.19', 149, 'a'*40, 'b'*40, 'c'*40, 'osx-arm64')
            evidence['sha256'] = '0'*64
            release.write_json(directory/'macos-osx-arm64-verification.json', evidence)
            with self.assertRaisesRegex(ValueError, 'hash mismatch'):
                release.validate_macos_evidence(directory, '0.3.19', 149, 'a'*40, 'b'*40, 'c'*40, 'osx-arm64')

    def test_macos_policy_requires_schema_and_valid_fingerprints(self):
        with tempfile.TemporaryDirectory() as root:
            root = Path(root)
            policy = root/'release/github-macos-signing-policy.json'
            policy.parent.mkdir()
            release.write_json(policy, {'schema_version': 1, 'signer_sha1': 'c'*40,
                                        'signer_sha256': 'd'*64, 'bundle_id': 'dev.termlink.desktop'})
            with patch.object(release, 'ROOT', root), patch.object(release, 'git', return_value=policy.read_text()):
                loaded, signer = release.read_macos_policy('a'*40)
            self.assertEqual(signer, 'c'*40)
            self.assertEqual(loaded['bundle_id'], 'dev.termlink.desktop')

    def test_publish_tag_with_macos_requires_and_records_self_signed_assets(self):
        with tempfile.TemporaryDirectory() as root:
            directory = Path(root)
            manifest = directory/'artifact-manifest.json'
            release.write_json(manifest, {'artifacts': [
                {'type': 'apk'}, {'type': 'setup'},
            ]})
            release.write_json(directory/'ci-verification.json', {
                'verified': True, 'source_revision': 'a'*40,
                'version': '0.3.19', 'build_number': 149,
                'manifest_sha256': release.sha256(manifest),
            })
            release.write_json(directory/'github-release.json', {'fixture': True})
            args = argparse.Namespace(directory=directory, tag='v0.3.19', revision='a'*40,
                                      with_macos=True, tag_object='b'*40)
            metadata = {'version': '0.3.19', 'build_number': 149, 'source_revision': 'a'*40,
                        'macos': True}
            with patch.object(release, 'client_tag_identity', return_value=dict(
                    version='0.3.19', build=149, platform='all', tag_object='b'*40)), \
                    patch.object(release, 'validate_bundle', return_value=metadata), \
                    patch.object(release, 'stage_bundle', return_value=12) as stage, \
                    patch.object(release, 'publish_bundle') as publish:
                release.publish_from_tag(args, unittest.mock.Mock())
            stage.assert_called_once()
            self.assertIn('Self-signed macOS', stage.call_args.args[3])
            publish.assert_called_once()

    def test_android_only_stage_resumes_exact_asset_set_without_windows_setup(self):
        with tempfile.TemporaryDirectory() as root:
            directory = Path(root)
            for name in release.expected_names('0.3.7', 137, {'apk'}):
                (directory/name).write_bytes(b'fixture')
            release.write_json(directory/'artifact-manifest.json', dict(version='0.3.7', build_number=137,
                source_revision='a'*40, core_revision='e'*40, artifacts=[dict(type='apk')]))
            notes = directory/'notes.md'
            notes.write_text('fixture notes')
            args = argparse.Namespace(directory=directory, notes=notes)
            api = unittest.mock.Mock()
            api.token = 'fixture'
            polls = 0
            def request(path, method='GET', value=None):
                nonlocal polls
                if path.endswith('/runs?event=workflow_dispatch&per_page=20'):
                    polls += 1
                    metadata = release.sha256(directory/'github-release.json')
                    return dict(workflow_runs=[] if polls == 1 else [dict(id=18,
                        display_title='Verify release 12 '+metadata, status='completed', conclusion='success')])
                if path == '/releases?per_page=100':
                    return [dict(id=12, tag_name='v0.3.7', target_commitish='a'*40, draft=True, body=notes.read_text())]
                if path == '/releases/12/assets?per_page=100':
                    return [dict(name=name, size=(directory/name).stat().st_size,
                        digest='sha256:'+release.sha256(directory/name))
                        for name in release.expected_names('0.3.7', 137, {'apk'}) | {'github-release.json'}]
                if path.endswith('/dispatches'):
                    return None
                self.fail('Unexpected API operation: '+path)
            api.request.side_effect = request
            with patch.object(release, 'git', side_effect=lambda *args: '' if args[0] == 'status' else 'a'*40), \
                    patch.object(release, 'validate_bundle'), patch.object(release, 'publish') as publish, \
                    redirect_stdout(io.StringIO()):
                release.stage(args, api)
            publish.assert_called_once_with(args, api)
            self.assertNotIn('TermLink-Setup-0.3.7.137-x64.exe',
                {row['name'] for row in release.read_json(directory/'github-release.json')['files']})

    def test_tag_needs_matching_workflow_signature_evidence(self):
        with tempfile.TemporaryDirectory() as root:
            directory = Path(root)
            manifest = directory/'artifact-manifest.json'
            release.write_json(manifest, dict(artifacts=[dict(type='apk'), dict(type='setup')]))
            metadata = dict(version='0.3.19', build_number=149, source_revision='a'*40)
            evidence = dict(verified=True, manifest_sha256='b'*64, **metadata)
            release.write_json(directory/'ci-verification.json', evidence)
            args = argparse.Namespace(directory=directory, tag='v0.3.19', revision='a'*40,
                                      with_macos=False, tag_object='b'*40)
            with patch.object(release, 'client_tag_identity', return_value=dict(
                    version='0.3.19', build=149, platform='all', tag_object='b'*40)), \
                    patch.object(release, 'validate_bundle', return_value=metadata), \
                    patch.object(release, 'stage_bundle') as stage, patch.object(release, 'publish_bundle') as publish:
                with self.assertRaisesRegex(ValueError, 'verification evidence'):
                    release.publish_from_tag(args, unittest.mock.Mock())
                stage.assert_not_called()
                publish.assert_not_called()
                evidence['manifest_sha256'] = release.sha256(manifest)
                release.write_json(directory/'ci-verification.json', evidence)
                (directory/'github-release.json').touch()
                release.publish_from_tag(args, unittest.mock.Mock())
                stage.assert_called_once()
                publish.assert_called_once()

    def test_native_evidence_is_required_before_publish(self):
        with tempfile.TemporaryDirectory() as root:
            directory = Path(root)
            (directory/'ci-verification.json').write_text(json.dumps(dict(verified=False)))
            api = unittest.mock.Mock()
            args = argparse.Namespace(directory=directory, revision='a'*40, metadata_sha256='b'*64, verify_only=True)
            with patch.object(release, 'validate_bundle', return_value=dict(version='0.3.6', build_number=136)):
                with self.assertRaises(ValueError):
                    release.publish(args, api)
            api.request.assert_not_called()

    def test_download_never_forwards_api_authorization_to_asset_host(self):
        with tempfile.TemporaryDirectory() as root, patch.dict('os.environ', GH_TOKEN='fixture'):
            api = release.GitHub('example/repo')
            redirect = HTTPError(api.base, 302, 'redirect',
                                 {'Location': 'https://release-assets.githubusercontent.com/signed-asset'}, None)
            opener = unittest.mock.Mock()
            response = unittest.mock.MagicMock()
            opener.open.side_effect = [redirect, response]
            with patch.object(release, 'build_opener', return_value=opener), patch.object(release.shutil, 'copyfileobj'):
                api.download(12, Path(root)/'asset')
            first, second = [call.args[0] for call in opener.open.call_args_list]
            self.assertTrue(first.has_header('Authorization'))
            self.assertFalse(second.has_header('Authorization'))

    def test_bundles_bind_signed_packages_to_corresponding_source(self):
        for macos_only in (False, True):
            with self.subTest(macos_only=macos_only), tempfile.TemporaryDirectory() as root:
                root = Path(root)
                version, build, revision, core = '0.3.19', 149, 'a'*40, 'e'*40
                policy = root/'release/github-release-policy.json'
                policy.parent.mkdir()
                release.write_json(policy, dict(android_signer_sha256='c'*64, windows_signer_sha1='d'*40))
                mac_policy = dict(schema_version=1, signer_sha1='c'*40, signer_sha256='d'*64, bundle_id='dev.termlink.desktop')
                release.write_json(root/'release/github-macos-signing-policy.json', mac_policy)
                release.write_json(root/'terminal-core.macos.lock.json', dict(revision=core, source_dirty=False))
                library = b'fixture native binary'
                lock = dict(revision=core, source_dirty=False, artifacts=[dict(path='native/library.dll', sha256=hashlib.sha256(library).hexdigest())])
                release.write_json(root/'terminal-core.lock.json', lock)
                directory = root/'artifacts/release/0.3.19-149'
                directory.mkdir(parents=True)
                artifacts = []
                for rid in release.MACOS_RIDS:
                    name = release.macos_zip_name(version, build, rid)
                    (directory/name).write_bytes(b'fixture '+rid.encode())
                    evidence = dict(**mac_policy, verified=True, notarized=False, rid=rid, filename=name,
                        version=version, build_number=build, source_revision=revision, core_revision=core,
                        size=(directory/name).stat().st_size, sha256=release.sha256(directory/name))
                    release.write_json(directory/f'macos-{rid}-verification.json', evidence)
                    if macos_only:
                        artifacts.append(dict(path='artifacts/release/0.3.19-149/'+name, type='macos-zip',
                            platform='macos', rid=rid, version=version, size=evidence['size'], sha256=evidence['sha256']))
                if macos_only:
                    with self.assertRaisesRegex(ValueError, 'architecture'):
                        release.artifact_types_from_manifest({'artifacts': artifacts[:1]}, macos_only=True)
                    with self.assertRaisesRegex(ValueError, 'architecture'):
                        release.artifact_types_from_manifest({'artifacts': [artifacts[0], artifacts[0]]}, macos_only=True)
                else:
                    for kind, name in [('apk', 'TermLink-Android-0.3.19-149.apk'), ('setup', 'TermLink-Setup-0.3.19.149-x64.exe')]:
                        (directory/name).write_bytes(b'fixture '+kind.encode())
                        artifacts.append(dict(path='artifacts/release/0.3.19-149/'+name, type=kind, version=version,
                            size=(directory/name).stat().st_size, sha256=release.sha256(directory/name)))
                manifest = dict(version=version, build_number=build, source_revision=revision, core_revision=core,
                                release_mode='production', artifacts=artifacts)
                release.write_json(directory/'artifact-manifest.json', manifest)
                source = directory/'TermLink-0.3.19-149-source.zip'
                with zipfile.ZipFile(source, 'w') as archive:
                    row = dict(path='termlink/native/library.dll', size=len(library), sha256=hashlib.sha256(library).hexdigest())
                    info = zipfile.ZipInfo(row['path'])
                    info.external_attr = 0o100644 << 16
                    archive.writestr(info, library)
                    archive.writestr('README-SOURCE.md', 'fixture source')
                    archive.writestr('SOURCE-MANIFEST.json', json.dumps(dict(application_revision=revision,
                        core_revision=core, version=version, build_number=build, core_dependencies_vendored=True,
                        release_artifact_manifest=dict(sha256=release.sha256(directory/'artifact-manifest.json')), files=[row])))
                release.write_json(source.with_name(source.name+'.sha256.json'), dict(archive=source.name, sha256=release.sha256(source)))

                def fixture_git(*arguments):
                    if arguments[0] == 'show':
                        return (root/arguments[1].split(':', 1)[1]).read_text()
                    if arguments[0] == 'ls-tree':
                        blob = hashlib.sha1(b'blob '+str(len(library)).encode()+b'\0'+library).hexdigest()
                        return '100644 blob '+blob+'\tnative/library.dll\0'
                    return '' if arguments[0] == 'status' else revision

                with patch.object(release, 'ROOT', root), patch.object(release, 'git', side_effect=fixture_git):
                    metadata = release.prepare_bundle(directory, with_macos=not macos_only, macos_only=macos_only)
                    self.assertEqual(len(metadata['files']), 8 if macos_only else 10)
                    self.assertIn('SHA256SUMS', {row['name'] for row in metadata['files']})
                    digest = release.sha256(directory/'github-release.json')
                    self.assertEqual(release.validate_bundle(directory, revision, digest, with_macos=not macos_only, macos_only=macos_only), metadata)
                    with self.assertRaisesRegex(ValueError, 'metadata digest'):
                        release.validate_bundle(directory, revision, '0'*64, with_macos=not macos_only, macos_only=macos_only)
                    if macos_only:
                        identity = dict(version=version, build=build, platform='macos', tag_object='b'*40)
                        args = argparse.Namespace(directory=directory, tag='v'+version, revision=revision,
                                                with_macos=True, tag_object=identity['tag_object'])
                        api = unittest.mock.Mock()
                        with patch.object(release, 'client_tag_identity', return_value=identity), \
                                patch.object(release, 'stage_bundle', return_value=12) as stage, \
                                patch.object(release, 'publish_bundle') as publish:
                            release.publish_from_tag(args, api)
                            self.assertIn('Apple Silicon and Intel', stage.call_args.args[3])
                            self.assertNotIn('Android APK', stage.call_args.args[3])
                            self.assertEqual(publish.call_args.kwargs['tag_object'], args.tag_object)
                            identity['build'] += 1
                            with self.assertRaisesRegex(ValueError, 'batch does not match'):
                                release.publish_from_tag(args, api)
                            stage.assert_called_once()
                        extra = directory/'TermLink-Android-0.3.19-149.apk'
                        extra.touch()
                        with self.assertRaisesRegex(ValueError, 'Unexpected files'):
                            release.validate_bundle(directory, revision, macos_only=True)
                        extra.unlink()
                        changed = release.read_json(directory/'artifact-manifest.json')
                        changed['artifacts'].reverse()
                        release.write_json(directory/'artifact-manifest.json', changed)
                        with self.assertRaisesRegex(ValueError, 'different client manifest'):
                            release.prepare_bundle(directory, macos_only=True)
                    (directory/Path(artifacts[0]['path']).name).write_bytes(b'tampered')
                    with self.assertRaisesRegex(ValueError, 'Release file changed'):
                        release.validate_bundle(directory, revision, with_macos=not macos_only, macos_only=macos_only)


if __name__ == '__main__':
    unittest.main()
