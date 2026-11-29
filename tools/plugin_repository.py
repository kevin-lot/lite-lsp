"""Writes the updatePlugins.xml of a custom plugin repository for the plugin zip built by `./gradlew buildPlugin`.

An IDE given the URL of that file (Settings > Plugins > Manage Plugin Repositories) installs the plugin from it and
offers each new version as an update. Everything comes from the plugin.xml inside the zip: id, name, version, the
since/until builds; the zip itself is downloaded from [url].

Usage: tools/plugin_repository.py <lite-x.y.z.zip> <url of that zip> <updatePlugins.xml>"""
import sys
import zipfile
from io import BytesIO
from pathlib import Path
from xml.etree import ElementTree as ET


def descriptor(plugin_zip: Path) -> ET.Element:
    """The plugin.xml of the plugin's own jar (lib/<name>-<version>.jar) in [plugin_zip]."""
    with zipfile.ZipFile(plugin_zip) as outer:
        jars = [n for n in outer.namelist() if n.endswith(".jar") and "/lib/" in n]
        for jar in jars:
            with zipfile.ZipFile(BytesIO(outer.read(jar))) as inner:
                if "META-INF/plugin.xml" in inner.namelist():
                    return ET.fromstring(inner.read("META-INF/plugin.xml"))
    sys.exit(f"{plugin_zip}: no jar with a META-INF/plugin.xml")


def repository(plugin: ET.Element, url: str) -> ET.ElementTree:
    def text(tag: str) -> str:
        value = plugin.findtext(tag)
        if not value:
            sys.exit(f"plugin.xml: no <{tag}>")
        return value.strip()

    root = ET.Element("plugins")
    entry = ET.SubElement(root, "plugin", id=text("id"), url=url, version=text("version"))
    builds = plugin.find("idea-version")
    if builds is not None:
        ET.SubElement(entry, "idea-version", {k: v for k, v in builds.attrib.items() if k in ("since-build", "until-build")})
    ET.SubElement(entry, "name").text = text("name")
    vendor = plugin.find("vendor")
    if vendor is not None and vendor.text:
        ET.SubElement(entry, "vendor").text = vendor.text.strip()
    description = plugin.findtext("description")
    if description:
        ET.SubElement(entry, "description").text = description.strip()
    ET.indent(root)
    return ET.ElementTree(root)


def main():
    if len(sys.argv) != 4:
        sys.exit(__doc__)
    plugin_zip, url, out = Path(sys.argv[1]), sys.argv[2], Path(sys.argv[3])
    repository(descriptor(plugin_zip), url).write(out, encoding="UTF-8", xml_declaration=True)
    print("wrote", out)


if __name__ == "__main__":
    main()
