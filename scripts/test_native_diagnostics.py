import hashlib
import io
import json
import struct
import tempfile
import zipfile
import unittest
from pathlib import Path
from unittest.mock import patch
import check_native_diagnostics as d


# Independent historical pins, before the provider's namespace and handler rename.
HISTORICAL_COMPAT_CLASSES = {
    'tconstruct.PartBuilderBlockEntityMixin': '167ed1a4c24560cc35b4e7b4d370aa92b98212dd0dc8f7999921575117bb1e9a',
    'tconstruct.PartBuilderContainerWrapperMixin': '35878ff70f15800b6de1b5ae07c58f06d886f7d316823a24e88ed331f929d426',
    'tconstruct.PartBuilderPatternSlotPlacementMixin': 'e9e0006c03c87c0ae29372640b3e58bb06f169fac7269e5a750d333383226f27',
    'dynamictrees.NormalSeasonManagerMixin': '5805ee0fe52f752c26c2ec48e9a1f0828d837fe706daa0d08241050e7dc36f13',
    'ambientsounds.AmbientSoundEngineMixin': '0418bfd4b04eb8004eb66c70b382e10c7a06d84af372c3d3366c82b289be0489',
    'tconstruct.PartBuilderPatternSlotBackgroundMixin': 'f37024baa836eb38caf4ded7d389fd460b6103e17a8609643ad27d328ade2989',
    'weather2.FogAdjusterMixin': '74e16667f32e87273f500e4e014b095759f0163156534480f809c19dc33286b3',
}


def reverse_compat_rename_for_test(class_bytes):
    """Change only the two known ASCII prefixes inside class-file CONSTANT_Utf8 entries."""
    stream = io.BytesIO(class_bytes)

    def exact(size):
        payload = stream.read(size)
        if len(payload) != size:
            raise ValueError('truncated constant pool in provider regression fixture')
        return payload

    header = exact(10)
    if header[:4] != b'\xca\xfe\xba\xbe':
        raise ValueError('invalid class-file magic in provider regression fixture')
    output = bytearray(header)
    slots = struct.unpack('>H', header[8:10])[0]
    widths = {3: 4, 4: 4, 5: 8, 6: 8, 7: 2, 8: 2, 9: 4, 10: 4, 11: 4,
              12: 4, 15: 3, 16: 2, 17: 4, 18: 4, 19: 2, 20: 2}
    index = 1
    while index < slots:
        tag, = exact(1)
        output.append(tag)
        if tag == 1:
            length, = struct.unpack('>H', exact(2))
            value = exact(length).replace(b'com/goodcontent/crossmodfixes/', b'com/bettercontent/bettercompatfixes/')
            value = value.replace(b'cross_mod_fixes$', b'better_compat_fixes$')
            output.extend(struct.pack('>H', len(value)))
            output.extend(value)
        else:
            output.extend(exact(widths[tag]))
        index += 2 if tag in (5, 6) else 1
    output.extend(stream.read())
    return bytes(output)


def record(message, logger='mixin/', level='WARN', thread='main'):
    return f'[17Oct2026 12:00:00.123] [{thread}/{level}] [{logger}]: {message}\n'


class NativeDiagnosticsTest(unittest.TestCase):
    def setUp(self):
        self.header = 'Configuration file /fresh/config/font-common.toml is not correct. Correcting'
        self.key = 'Incorrect key charge.minimum was corrected from null to its default, 600. '
        self.metadata = {'directory': '/fresh', 'dist': 'DEDICATED_SERVER', 'mods': {'forge': '47.4.29'},
                         'corrections': {self.header: [self.key]}}

    def test_actual_pinned_native_inputs_and_tamper_rejection(self):
        d.validate_inputs()
        with self.assertRaises(ValueError):
            d.check_hash(b'changed native class', '0' * 64)

    def test_compat_provider_rename_and_required_single_part_builder_injection(self):
        current_classes = {mixin: digest for _, mixin, digest in d.TARGETS.values()}
        self.assertEqual(HISTORICAL_COMPAT_CLASSES.keys(), current_classes.keys())
        with zipfile.ZipFile(d.provider('cross-mod-fixes-and-tweaks', 'cross-mod-fixes-and-tweaks-0.1.9.jar')) as jar:
            for mixin, prior_digest in HISTORICAL_COMPAT_CLASSES.items():
                with self.subTest(mixin=mixin):
                    path = 'com/goodcontent/crossmodfixes/mixin/' + mixin.replace('.', '/') + '.class'
                    current_bytes = d.read_entry(jar, path)
                    self.assertEqual(current_classes[mixin], hashlib.sha256(current_bytes).hexdigest())
                    prior_bytes = reverse_compat_rename_for_test(current_bytes)
                    if mixin == 'tconstruct.PartBuilderBlockEntityMixin':
                        # This class also consolidated the optional MCP/SRG handlers into one
                        # required injection. Neither historical version is accepted at runtime.
                        self.assertNotIn(current_classes[mixin], (prior_digest,
                            'bcb9b605154ac9e4f988678ece77b8fb9dc46deeb4e4dd6a414aa4f1ab8bd803'))
                        self.assertNotIn(b'allowFreehandRecipeDiscoveryInDevelopment', current_bytes)
                        for target in (b';m_8020_(I)', b';getItem(I)'):
                            self.assertIn(target, current_bytes)
                        self.assertEqual('715aa44737cdb4bba39c08adf5089388475cdd62f96e41bcf6b7753ae33ea04e',
                                         hashlib.sha256(prior_bytes).hexdigest())
                    elif mixin == 'dynamictrees.NormalSeasonManagerMixin':
                        # The optional target now delegates context installation rather
                        # than shadowing a mutable field. Reject the rename-only build.
                        self.assertNotIn(current_classes[mixin], (prior_digest,
                            '17bc355695c7bccd809d848d68a19d9c9b07e0455c3fbe5cb0eb5d31502f1e32'))
                        self.assertIn(b'Lorg/spongepowered/asm/mixin/Pseudo;', current_bytes)
                        self.assertIn(b'com/goodcontent/crossmodfixes/compat/DynamicTreesSeasonContexts', current_bytes)
                        self.assertNotIn(b'seasonContextMap', current_bytes)
                        self.assertEqual('c049d3906c11789a31c2d205f4552970c27e38f3b98b7bc78bd3722d5f5f6826',
                                         hashlib.sha256(prior_bytes).hexdigest())
                    else:
                        self.assertEqual(prior_digest, hashlib.sha256(prior_bytes).hexdigest())
                    with self.assertRaisesRegex(ValueError, 'sha256 mismatch'):
                        d.check_hash(prior_bytes, current_classes[mixin])

    def test_validate_inputs_rejects_duplicate_mapped_class(self):
        contents = io.BytesIO()
        name = 'net/minecraftforge/common/ForgeConfigSpec.class'
        with zipfile.ZipFile(contents, 'w') as jar:
            jar.writestr(name, b'first')
            with self.assertWarns(UserWarning):
                jar.writestr(name, b'second')
        with tempfile.TemporaryDirectory() as temp:
            mapped = Path(temp) / 'mapped.jar'
            mapped.write_bytes(contents.getvalue())
            with patch.object(d, 'MAPPED', mapped), patch.object(d, 'NETTY', mapped), \
                 patch.object(d, 'LANGUAGES', {}), patch.object(d, 'check_hash'):
                with self.assertRaisesRegex(ValueError, 'expected exactly one archive entry'):
                    d.validate_inputs()

    def test_message_free_throwable_headers_fail_with_or_without_envelope(self):
        messages = ['java.lang.NullPointerException', 'Caused by: java.io.EOFException',
                    'Exception in thread "worker" java.lang.StackOverflowError']
        for message in messages:
            for header in (message, record(message)):
                with self.subTest(header=header):
                    failures, _ = d.scan_operations([header, '\tat example.Work.run(Work.java:12)'])
                    self.assertEqual([1], [number for number, _ in failures])

    def test_main_requires_a_timestamp_valid_record_in_each_log(self):
        valid = record('server started', level='INFO')
        invalid = valid.replace('17Oct2026', '99Oct2026')
        with tempfile.TemporaryDirectory() as temp, patch.object(d, 'validate_inputs'):
            run = Path(temp)
            (run / 'logs').mkdir()
            (run / 'native-diagnostic-inputs.json').write_text(json.dumps(dict(self.metadata, nonce='test', directory=temp)))
            (run / 'native-diagnostic-nonce').write_text('test')
            logs = tuple(run / 'logs' / name for name in ('debug.log', 'latest.log'))
            for log in logs:
                log.write_text(valid)
            self.assertEqual(0, d.main(run))
            for log in logs:
                for text in ('', 'truncated\n', invalid, valid + '\nCaused by: java.io.EOFException\n'):
                    with self.subTest(log=log.name, text=text):
                        log.write_text(text)
                        self.assertEqual(1, d.main(run))
                log.write_text(valid)

    def test_exact_optional_targets_language_metadata_and_union_inputs(self):
        self.metadata['dist'] = 'CLIENT'
        lines = []
        for target, (_, mixin, _) in d.TARGETS.items():
            lines += [record(f'Error loading class: {target.replace(".", "/")} (java.lang.ClassNotFoundException: {target})'),
                      record(f'@Mixin target {target} was not found cross_mod_fixes.mixins.json:{mixin}')]
        for name, digest in d.LANGUAGES.items():
            lines.append(record(f'Mod file {d.module_file(name, digest)} is missing mods.toml file',
                                'net.minecraftforge.fml.loading.moddiscovery.ModFileParser/LOADING'))
        for folder in ('assets', 'data'):
            lines.append(record(f"Assets URL 'union:{d.MAPPED}%23181!/{folder}/.mcassetsroot' uses unexpected schema",
                                'net.minecraft.server.packs.VanillaPackResourcesBuilder/', thread='Render thread'))
        failures, counts = d.inspect(lines * 3, self.metadata)
        self.assertEqual([], failures)
        self.assertEqual(len(lines) * 3, sum(counts.values()))
        self.assertEqual(12, counts['native-language-metadata'])

    def test_classification_still_requires_context_but_correctness_does_not_require_a_label(self):
        target = next(iter(d.CLIENT_TARGETS))
        _, mixin, _ = d.TARGETS[target]
        line = record(f'@Mixin target {target} was not found cross_mod_fixes.mixins.json:{mixin}')
        self.assertEqual({'unclassified-warning': 1}, d.inspect([line], self.metadata)[1])
        self.metadata['dist'] = 'CLIENT'
        self.assertEqual({'absent-optional-target': 1}, d.inspect([line], self.metadata)[1])
        self.metadata['mods'][d.TARGETS[target][0]] = 'present'
        failures, counts = d.inspect([line], self.metadata)
        self.assertEqual([], failures)
        self.assertEqual({'unclassified-warning': 1}, counts)

    def test_config_context_is_per_thread_and_repetition_is_observed(self):
        logger = 'net.minecraftforge.common.ForgeConfigSpec/CORE'
        lines = [record(self.header, logger), record(self.key, logger)]
        failures, counts = d.inspect(lines * 2, self.metadata)
        self.assertEqual([], failures)
        self.assertEqual(4, counts['registered-native-first-defaults'])
        failures, counts = d.inspect([record(self.header, logger), record(self.key, logger, thread='Server thread')], self.metadata)
        self.assertEqual([], failures)
        self.assertEqual(1, counts['unclassified-warning'])

    def test_unknown_config_header_resets_registered_defaults_context(self):
        logger = 'net.minecraftforge.common.ForgeConfigSpec/CORE'
        unknown = 'Configuration file /fresh/config/unregistered.toml is not correct. Correcting'
        _, counts = d.inspect([record(self.header, logger), record(unknown, logger), record(self.key, logger)], self.metadata)
        self.assertEqual({'registered-native-first-defaults': 1, 'unclassified-warning': 2}, counts)

    def test_loopback_fixture_rejects_duplicate_alias_and_continuation_properties(self):
        canonical = 'online-mode=false\nserver-ip=127.0.0.1\n'
        self.assertTrue(d.loopback_offline_properties('# saved fixture\n' + canonical))
        for invalid in ('server-ip=0.0.0.0\n', 'online-mode=true\n', 'server\\u002dip=0.0.0.0\n',
                        'server-ip : 0.0.0.0\n', 'other=continued\\\n', 'motd=x\vserver-ip=0.0.0.0\n'):
            self.assertFalse(d.loopback_offline_properties(canonical + invalid), invalid)

    def test_client_assets_and_offline_notices_are_diagnostics_not_count_gates(self):
        self.metadata['dist'] = 'CLIENT'
        lines = [record('Shader rendertype_entity_translucent_emissive could not find sampler named Sampler2 in the specified shader program.',
                        'net.minecraft.client.renderer.ShaderInstance/', thread='Render thread')]
        for event in ('item.goat_horn.play', 'entity.goat.screaming.horn_break'):
            lines.append(record('Missing sound for event: minecraft:' + event,
                                'net.minecraft.client.sounds.SoundEngine/', thread='Render thread'))
        failures, counts = d.inspect(lines * 5, self.metadata)
        self.assertEqual([], failures)
        self.assertEqual(5, counts['vanilla-dead-sampler'])
        self.assertEqual(10, counts['vanilla-undefined-sound-placeholder'])
        self.metadata.update(dist='DEDICATED_SERVER', loopback_offline=True)
        notices = [record(message, 'net.minecraft.server.dedicated.DedicatedServer/', thread='Server thread') for message in d.OFFLINE]
        self.assertEqual(8, d.inspect(notices * 2, self.metadata)[1]['declared-loopback-offline-fixture'])
        self.assertEqual([], d.inspect(notices[:1], self.metadata)[0])

    def test_unknown_repeated_timing_and_malformed_warnings_are_not_correctness(self):
        lines = [record('unclassified advisory')] * 3501 + [
            record("Can't keep up! Is the server overloaded? Running 3000ms or 60 ticks behind"),
            record("Mod 'timed_expeditions' took 1.2 s to run a deferred task."),
            record('advisory').replace('17Oct2026', '99Oct2026'),
            record('advisory').replace('[main/WARN]', 'main/WARN]')]
        self.assertEqual([], d.inspect(lines, self.metadata)[0])

    def test_error_severity_never_uses_a_compatibility_exemption(self):
        messages = ['Missing sound for event: minecraft:item.goat_horn.play', 'new advisory',
                    "Can't keep up! Is the server overloaded? Running 3000ms or 60 ticks behind"]
        for severity in ('ERROR', 'FATAL'):
            lines = [record(message, level=severity) for message in messages]
            self.assertEqual([1, 2, 3], [number for number, _ in d.inspect(lines, self.metadata)[0]])
        self.assertTrue(d.inspect(['garbled [main/ERROR] advisory'], self.metadata)[0])
        self.assertEqual([], d.inspect([record('quoted /ERROR] is text', level='INFO')], self.metadata)[0])

    def test_actual_operation_failures_block_at_any_severity_and_without_envelope(self):
        messages = ['Registry Object not present: font:missing', 'Registry registration failed',
                    'Error loading KubeJS script', 'KubeJS errors found [2]', 'Failed to save world',
                    'Corrupted chunk data', 'Mixin apply failed', 'java.lang.IllegalStateException: unexpected',
                    'java.lang.AssertionError: invariant', 'java.lang.OutOfMemoryError: heap']
        for severity in ('INFO', 'WARN', 'ERROR', 'FATAL'):
            lines = [record(message, level=severity) for message in messages]
            self.assertEqual(len(lines), len(d.inspect(lines, self.metadata)[0]))
        self.assertEqual(len(messages), len(d.inspect(messages, self.metadata)[0]))

    def test_fixture_version_and_input_hash_remain_gates(self):
        self.metadata['mods']['forge'] = 'different'
        with self.assertRaises(ValueError):
            d.inspect([], self.metadata)
        with self.assertRaises(ValueError):
            d.check_hash(b'changed native class', '0' * 64)


class OptionalNativeProbeTest(unittest.TestCase):
    def jarjar(self, **kwargs):
        return record('Failed to load resource META-INF/jarjar/metadata.json from nativeFixture, '
                      'it does not contain dependency information.',
                      logger='net.minecraftforge.fml.loading.moddiscovery.AbstractJarFileDependencyLocator/',
                      level='DEBUG', **kwargs)

    def netty(self, array=False):
        if array:
            message = 'jdk.internal.misc.Unsafe.allocateUninitializedArray(int): unavailable'
            heading = ('java.lang.IllegalAccessException: class io.netty.util.internal.PlatformDependent0$7 '
                       '(in module io.netty.common) cannot access class jdk.internal.misc.Unsafe '
                       '(in module java.base) because module java.base does not export jdk.internal.misc to module io.netty.common')
            frame = '\tat io.netty.util.internal.PlatformDependent0$7.run(PlatformDependent0.java:410) ~[netty-common-4.1.82.Final.jar:4.1.82.Final]'
        else:
            message = 'direct buffer constructor: unavailable'
            heading = 'java.lang.UnsupportedOperationException: Reflective setAccessible(true) disabled'
            frame = '\tat io.netty.util.internal.ReflectionUtil.trySetAccessible(ReflectionUtil.java:31) ~[netty-common-4.1.82.Final.jar:4.1.82.Final]'
        return [record(message, logger='io.netty.util.internal.PlatformDependent0/', level='DEBUG'), heading, frame]

    def test_optional_jarjar_miss_is_exact_debug_diagnostic_without_count_budget(self):
        lines = [self.jarjar()] * 20
        failures, counts = d.scan_operations(lines)
        self.assertEqual([], failures)
        self.assertEqual(20, counts['native-optional-jarjar-probe'])
        for text in [self.jarjar().replace('/DEBUG]', '/ERROR]'),
                     self.jarjar().replace('/DEBUG]', '/FATAL]'),
                     self.jarjar().replace('/DEBUG]', '/WARN]'),
                     self.jarjar(thread='Server thread'),
                     self.jarjar().replace('AbstractJarFileDependencyLocator/', 'OtherLocator/'),
                     self.jarjar().replace('metadata.json', 'required.json'),
                     self.jarjar().replace('nativeFixture', 'nativeFixture AssertionError: invariant'),
                     self.jarjar().replace('nativeFixture', 'nativeFixture OutOfMemoryError: heap'),
                     self.jarjar().replace('it does not contain dependency information.', 'JSON is malformed.'),
                     self.jarjar().rstrip() + ' java.lang.AssertionError: failure',
                     self.jarjar().replace('17Oct2026', '99Oct2026')]:
            with self.subTest(text=text):
                self.assertTrue(d.scan_operations([text])[0])

    def test_caught_netty_reflection_stack_has_record_and_frame_provenance(self):
        lines = (self.netty() + self.netty(array=True)) * 12
        failures, counts = d.scan_operations(lines)
        self.assertEqual([], failures)
        self.assertEqual(24, counts['native-netty-reflection-probe'])
        # A debug capability miss without a throwable is also not a failed operation.
        self.assertEqual([], d.scan_operations(self.netty()[:1])[0])

    def test_netty_context_cannot_be_borrowed_by_other_loggers_threads_levels_or_records(self):
        for array in (False, True):
            original = self.netty(array)
            variants = []
            for old, new in [('/DEBUG]', '/ERROR]'), ('/DEBUG]', '/FATAL]'),
                             ('/DEBUG]', '/INFO]'), ('main/DEBUG', 'Server thread/DEBUG'),
                             ('io.netty.util.internal.PlatformDependent0/', 'other/'),
                             ('17Oct2026', '99Oct2026')]:
                variants.append([original[0].replace(old, new), *original[1:]])
            variants += [original[1:], original[:2],
                         [original[0], record('unrelated', level='INFO'), *original[1:]],
                         [original[0], '', *original[1:]],
                         [original[0], original[1], '\tat unrelated.Probe.run(Probe.java:1)'],
                         [original[0], original[1] + ' extra failure payload', original[2]]]
            for lines in variants:
                with self.subTest(lines=lines):
                    self.assertTrue(d.scan_operations(lines)[0])

    def test_debug_probe_does_not_hide_separate_failures_causes_or_uncaught_errors(self):
        for failure in ['java.lang.AssertionError: invariant', 'java.lang.OutOfMemoryError: heap',
                        'java.lang.Error: catastrophic', 'java.lang.Exception: uncaught',
                        'Caused by: java.lang.IllegalStateException: failed',
                        'Exception in thread "server" java.lang.IllegalStateException: uncaught',
                        'Failed to load required registry data', 'Error loading KubeJS script']:
            lines = self.netty() + [failure]
            findings = d.scan_operations(lines)[0]
            self.assertIn((len(lines), failure), findings)
        error = record('direct buffer constructor: unavailable', logger='io.netty.util.internal.PlatformDependent0/', level='ERROR')
        self.assertTrue(d.scan_operations([error])[0])
        self.assertTrue(d.scan_operations([record('Failed to read required save data', level='DEBUG')])[0])

    def test_public_inspect_reports_probe_categories_and_still_blocks_following_error(self):
        metadata = {'dist': 'DEDICATED_SERVER', 'mods': {'forge': '47.4.29'}, 'corrections': {}}
        lines = self.netty() + [self.jarjar()]
        failures, counts = d.inspect(lines, metadata)
        self.assertEqual([], failures)
        self.assertEqual(1, counts['native-netty-reflection-probe'])
        self.assertEqual(1, counts['native-optional-jarjar-probe'])
        error = record('Failed to save required world data', level='ERROR')
        failures, _ = d.inspect(lines + [error], metadata)
        self.assertIn((len(lines) + 1, error.rstrip()), failures)

    def test_jarjar_debug_probe_does_not_hide_following_unstructured_failure(self):
        self.assertEqual([(2, 'java.lang.IllegalStateException: required resource failure')],
                         d.scan_operations([self.jarjar(), 'java.lang.IllegalStateException: required resource failure'])[0])


class CompatDescriptorContractTest(unittest.TestCase):
    def setUp(self):
        self.payloads = {'fixture.Common': b'pinned common target class',
                         'fixture.Client': b'pinned client target class'}
        self.targets = {f'native.Target{index}': ('optional_mod', mixin, hashlib.sha256(payload).hexdigest())
                        for index, (mixin, payload) in enumerate(self.payloads.items())}
        self.config = {'required': False, 'minVersion': '0.8',
                       'package': 'com.goodcontent.crossmodfixes.mixin',
                       'plugin': 'com.goodcontent.crossmodfixes.compat.plugin.BetterContentMixinPlugin',
                       'compatibilityLevel': 'JAVA_17', 'injectors': {'defaultRequire': 0},
                       'mixins': ['fixture.Common'], 'client': ['fixture.Client'], 'server': []}

    def validate(self, config, *, payloads=None, omit=()):
        archive = io.BytesIO()
        with zipfile.ZipFile(archive, 'w') as jar:
            jar.writestr('cross_mod_fixes.mixins.json', json.dumps(config, sort_keys=True, indent=3))
            for mixin, data in (self.payloads if payloads is None else payloads).items():
                if mixin not in omit:
                    jar.writestr('com/goodcontent/crossmodfixes/mixin/' + mixin.replace('.', '/') + '.class', data)
        archive.seek(0)
        with zipfile.ZipFile(archive) as jar:
            d.validate_compat_inputs(jar, self.targets, client_targets={'fixture.Client'})

    def test_unrelated_inventory_and_descriptor_formatting_do_not_change_contract(self):
        self.validate(self.config)
        self.config['mixins'].insert(0, 'unrelated.NewIntegrationMixin')
        self.config['client'].append('unrelated.NewVisualMixin')
        self.validate(self.config)

    def test_required_package_plugin_mapping_and_loader_policy_drift_fail(self):
        for key, value in [('required', True), ('required', 0), ('package', 'other.mixin'),
                           ('plugin', 'other.Plugin'), ('plugin', None),
                           ('plugin', 'com.goodcontent.crossmodfixes.mixin.BetterContentMixinPlugin'),
                           ('plugin', 'com.goodcontent.crossmodfixes.compat.plugin.TreasureUrnMixinPlugin'),
                           ('plugin', 'com.goodcontent.crossmodfixes.compat.plugin.Oc2rMixinPlugin'),
                           ('compatibilityLevel', 'JAVA_21'),
                           ('minVersion', '0.9'), ('refmap', 'other.refmap.json'),
                           ('injectors', {'defaultRequire': 1}), ('injectors', {'defaultRequire': False})]:
            changed = dict(self.config, **{key: value})
            with self.subTest(key=key, value=value), self.assertRaisesRegex(ValueError, 'cross_mod_fixes.mixins.json'):
                self.validate(changed)

    def test_missing_plugin_identity_fails(self):
        changed = dict(self.config)
        del changed['plugin']
        with self.assertRaisesRegex(ValueError, 'cross_mod_fixes.mixins.json.*plugin'):
            self.validate(changed)

    def test_relevant_missing_duplicate_or_wrong_side_mapping_fails(self):
        for config in [dict(self.config, mixins=[]), dict(self.config, client=[]),
                       dict(self.config, mixins=['fixture.Common', 'fixture.Common']),
                       dict(self.config, mixins=['fixture.Common', 'fixture.Client']),
                       dict(self.config, mixins=[], server=['fixture.Common']),
                       dict(self.config, mixins=['fixture.Client'], client=['fixture.Common']),
                       dict(self.config, client='fixture.Client')]:
            with self.subTest(config=config), self.assertRaisesRegex(ValueError, 'cross_mod_fixes.mixins.json'):
                self.validate(config)

    def test_relevant_class_bytes_and_missing_archive_entries_fail_with_context(self):
        for mixin in self.payloads:
            changed = dict(self.payloads, **{mixin: b'changed target annotations or executable mapping'})
            with self.subTest(mixin=mixin), self.assertRaisesRegex(ValueError, mixin.split('.')[-1] + r'\.class.*sha256 mismatch'):
                self.validate(self.config, payloads=changed)
            with self.assertRaisesRegex(ValueError, mixin.split('.')[-1] + r'\.class.*exactly one'):
                self.validate(self.config, omit={mixin})


if __name__ == '__main__':
    unittest.main()
