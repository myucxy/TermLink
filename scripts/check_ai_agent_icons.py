"""Keep Android, iOS, POSIX discovery, and desktop help URLs aligned with the host's discoverable AI Agents."""
import argparse
from pathlib import Path
import re
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
ENTRY = re.compile(r'^\s*"([a-z0-9-]+)"\s+to\s+AiAgentBrand\("[^"\n]+",\s*R\.drawable\.([a-z0-9_]+)\)', re.M)
IOS_CASE = re.compile(r'^\s*case\s+([^:]+):\s*"(ai_agent_[a-z0-9_]+)"', re.M)
POSIX_AGENT = re.compile(r'new\(\s*"([a-z0-9-]+)"\s*,')
PORTABLE_AGENT = re.compile(r'\(\s*"([a-z0-9-]+)"\s*,\s*"[^"]+"\s*,\s*"[a-z]+"')
HELP_URL = re.compile(r'^\s*"([a-z0-9-]+)"\s*=>\s*"https://', re.M)


def check(discovery, brands, resources, ios_options=None, ios_assets=None,
          posix_discovery=None, portable_discovery=None, win_help=None, mac_help=None):
    agents = set(re.findall(r'new\s+AiAgentInstallation\(\s*"([a-z0-9-]+)"', discovery))
    if not agents:
        return ['No host Agent declarations found; update this checker for the new discovery format.']
    registry = brands.split('internal val aiAgentBrands = mapOf(', 1)
    if len(registry) != 2 or '\n)' not in registry[1]:
        return ['Android Agent brand registry format changed; update this checker.']
    entries = ENTRY.findall(registry[1].split('\n)', 1)[0])
    errors = []
    if len(entries) != len({agent for agent, _ in entries}):
        errors.append('Duplicate Android Agent brand IDs.')
    icons = dict(entries)
    if len(icons.values()) != len(set(icons.values())):
        errors.append('Each Agent must declare its own product icon resource.')
    for agent in sorted(agents):
        if agent not in icons:
            errors.append(f'{agent}: Android product name and icon are missing from aiAgentBrands.')
        elif icons[agent] not in resources:
            errors.append(f'{agent}: packaged icon {icons[agent]} is missing.')

    if ios_options is not None:
        ios_map = {}
        for labels, asset in IOS_CASE.findall(ios_options):
            for token in re.findall(r'"([a-z0-9 -]+)"', labels):
                ios_map[token] = asset
        for agent in sorted(agents):
            if agent not in ios_map:
                errors.append(f'{agent}: iOS AgentBrand.asset mapping is missing.')
            elif ios_assets is not None and ios_map[agent] not in ios_assets:
                errors.append(f'{agent}: iOS imageset {ios_map[agent]} is missing.')
            elif agent in icons and ios_map[agent] != icons[agent]:
                errors.append(f'{agent}: iOS asset {ios_map[agent]} differs from Android icon {icons[agent]}.')

    if posix_discovery is not None:
        posix_agents = set(POSIX_AGENT.findall(posix_discovery))
        for agent in sorted(agents - posix_agents):
            errors.append(f'{agent}: missing from PosixAiAgentDiscovery.')

    if portable_discovery is not None:
        portable_agents = set(PORTABLE_AGENT.findall(portable_discovery)) | {'codex', 'zcode'}
        for agent in sorted(agents - portable_agents):
            errors.append(f'{agent}: missing from PortableAdditionalAiDiscovery.')

    if win_help is not None:
        win_urls = set(HELP_URL.findall(win_help))
        for agent in sorted(agents - win_urls):
            errors.append(f'{agent}: missing from WindowsDesktopOperations.OpenAgentHelpAsync.')

    if mac_help is not None:
        mac_urls = set(HELP_URL.findall(mac_help))
        for agent in sorted(agents - mac_urls):
            errors.append(f'{agent}: missing from MacDesktopOperations.OpenAgentHelpAsync.')

    return errors


def self_test():
    discovery = 'new AiAgentInstallation("fixture", "Fixture")'
    brands = 'internal val aiAgentBrands = mapOf(\n "fixture" to AiAgentBrand("Fixture", R.drawable.ai_agent_fixture),\n)'
    ios = 'case "fixture": "ai_agent_fixture"\n'
    posix = 'new("fixture", "Fixture", "acp", "fixture", ["--help"], "--acp", [])'
    portable = '("fixture", "Fixture", "acp", "fixture"),'
    help_src = '"fixture" => "https://example.com/",\n'
    assert not check(discovery, brands, {'ai_agent_fixture'}, ios, {'ai_agent_fixture'}, posix, portable, help_src, help_src)
    assert check(discovery + '\nnew AiAgentInstallation("added", "Added")', brands, {'ai_agent_fixture'})
    assert check(discovery, brands, set())
    assert check(discovery, brands.replace('\n)', '\n "fixture" to AiAgentBrand("Duplicate", R.drawable.ai_agent_fixture),\n)'), {'ai_agent_fixture'})
    assert check(discovery, brands.replace('\n)', '\n "other" to AiAgentBrand("Other", R.drawable.ai_agent_fixture),\n)'), {'ai_agent_fixture'})
    assert check('', brands, {'ai_agent_fixture'})
    assert check(discovery, '', {'ai_agent_fixture'})
    assert check(discovery, brands, {'ai_agent_fixture'}, '', {'ai_agent_fixture'})
    assert check(discovery, brands, {'ai_agent_fixture'}, ios, set())
    assert check(discovery, brands, {'ai_agent_fixture'}, ios, {'ai_agent_fixture'}, '', portable, help_src, help_src)
    assert check(discovery, brands, {'ai_agent_fixture'}, ios, {'ai_agent_fixture'}, posix, '', help_src, help_src)
    assert check(discovery, brands, {'ai_agent_fixture'}, ios, {'ai_agent_fixture'}, posix, portable, '', help_src)
    assert check(discovery, brands, {'ai_agent_fixture'}, ios, {'ai_agent_fixture'}, posix, portable, help_src, '')
    print('Agent icon checker self-test passed: missing Agent, missing resource, duplicate, iOS, POSIX, portable and help URL detection.')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--self-test', action='store_true')
    if parser.parse_args().self_test:
        self_test()
    discovery = '\n'.join(p.read_text(encoding='utf-8-sig') for p in (ROOT/'win-agent/src/Common').glob('*Ai*Discovery*.cs'))
    brands = (ROOT/'android/app/src/main/kotlin/dev/termlink/product/AiAgentGroups.kt').read_text(encoding='utf-8-sig')
    resources = {p.stem for directory in (ROOT/'android/app/src/main/res').glob('drawable*') for p in directory.iterdir() if p.is_file()}
    ios_options = (ROOT/'ios/TermLink/Features/AI/AIOptions.swift').read_text(encoding='utf-8-sig')
    ios_assets = {p.stem for p in (ROOT/'ios/TermLink/Resources/Assets.xcassets').glob('ai_agent_*.imageset') if p.is_dir()}
    posix_discovery = (ROOT/'pc-client/src/Unix/PosixAiAgentDiscovery.cs').read_text(encoding='utf-8-sig')
    portable_discovery = (ROOT/'pc-client/src/Agent.AI/PortableAdditionalAiDiscovery.cs').read_text(encoding='utf-8-sig')
    win_help = (ROOT/'pc-client/src/Windows/WindowsDesktopOperations.cs').read_text(encoding='utf-8-sig')
    mac_help = (ROOT/'pc-client/src/MacOS/MacDesktopOperations.cs').read_text(encoding='utf-8-sig')
    errors = check(discovery, brands, resources, ios_options, ios_assets, posix_discovery, portable_discovery, win_help, mac_help)
    for directory in (ROOT/'android/app/src/main/res').glob('drawable*'):
        for path in directory.glob('ai_agent_*.xml'):
            try:
                if ET.parse(path).getroot().tag != 'vector':
                    errors.append(f'{path.name}: expected an Android VectorDrawable.')
            except ET.ParseError:
                errors.append(f'{path.name}: malformed icon XML.')
    if errors:
        raise SystemExit('\n'.join(errors))
    agents = sorted(set(re.findall(r'new\s+AiAgentInstallation\(\s*"([a-z0-9-]+)"', discovery)))
    print('Agent icon & cross-platform coverage passed: ' + ', '.join(agents))


if __name__ == '__main__':
    main()
