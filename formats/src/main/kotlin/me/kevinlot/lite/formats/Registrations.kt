// What the platform makes or finds by class name, for each format: its extensions, its file type and its language.

package me.kevinlot.lite.formats

import com.intellij.icons.AllIcons
import me.kevinlot.lite.formats.build.Fish
import me.kevinlot.lite.formats.build.Just
import me.kevinlot.lite.formats.build.Make
import me.kevinlot.lite.formats.config.Arb
import me.kevinlot.lite.formats.config.Codeowners
import me.kevinlot.lite.formats.config.Env
import me.kevinlot.lite.formats.config.Hocon
import me.kevinlot.lite.formats.config.Ignore
import me.kevinlot.lite.formats.config.Ini
import me.kevinlot.lite.formats.config.Json5
import me.kevinlot.lite.formats.config.Kdl
import me.kevinlot.lite.formats.config.Properties
import me.kevinlot.lite.formats.config.Toml
import me.kevinlot.lite.formats.config.Yaml
import me.kevinlot.lite.formats.data.Csv
import me.kevinlot.lite.formats.data.Log
import me.kevinlot.lite.formats.data.Sql
import me.kevinlot.lite.formats.diagram.D2
import me.kevinlot.lite.formats.diagram.Mermaid
import me.kevinlot.lite.formats.infra.Dockerfile
import me.kevinlot.lite.formats.infra.Hcl
import me.kevinlot.lite.formats.spec.Bnf
import me.kevinlot.lite.formats.spec.Bruno
import me.kevinlot.lite.formats.spec.Gherkin
import me.kevinlot.lite.formats.spec.JFlex
import me.kevinlot.lite.formats.spec.Rego
import me.kevinlot.lite.formats.template.Css
import me.kevinlot.lite.formats.template.Handlebars
import me.kevinlot.lite.formats.template.Jinja
import me.kevinlot.lite.formats.template.Mustache
import me.kevinlot.lite.formats.template.Sass
import me.kevinlot.lite.formats.template.Scss

/**
 * The file type of each format, by the id of the format. Lazy: a file type needs its language, which needs its format.
 */
val FMT_FILE_TYPES: Map<FormatId, FmtFileType> by lazy {
    listOf(
        TomlFileType,
        YamlFileType,
        KdlFileType,
        IniFileType,
        EnvFileType,
        Json5FileType,
        CsvFileType,
        SqlFileType,
        HoconFileType,
        DockerfileFileType,
        CssFileType,
        ScssFileType,
        SassFileType,
        IgnoreFileType,
        MakeFileType,
        JustFileType,
        HclFileType,
        FishFileType,
        BrunoFileType,
        CodeownersFileType,
        D2FileType,
        GherkinFileType,
        HandlebarsFileType,
        JFlexFileType,
        JinjaFileType,
        MermaidFileType,
        MustacheFileType,
        PropertiesFileType,
        RegoFileType,
        ArbFileType,
        LogFileType,
        BnfFileType,
    )
        .associateBy { it.format.id }
}

class ArbExtensions : FmtExtensions(
    Arb,
)

class BnfExtensions : FmtExtensions(
    Bnf,
)

class BrunoExtensions : FmtExtensions(
    Bruno,
)

class CodeownersExtensions : FmtExtensions(
    Codeowners,
)

class CssExtensions : FmtExtensions(
    Css,
)

class CsvExtensions : FmtExtensions(
    Csv,
)

class D2Extensions : FmtExtensions(
    D2,
)

class DockerfileExtensions : FmtExtensions(
    Dockerfile,
)

class EnvExtensions : FmtExtensions(
    Env,
)

class FishExtensions : FmtExtensions(
    Fish,
)

class GherkinExtensions : FmtExtensions(
    Gherkin,
)

class HandlebarsExtensions : FmtExtensions(
    Handlebars,
)

class HclExtensions : FmtExtensions(
    Hcl,
)

class HoconExtensions : FmtExtensions(
    Hocon,
)

class IgnoreExtensions : FmtExtensions(
    Ignore,
)

class IniExtensions : FmtExtensions(
    Ini,
)

class JFlexExtensions : FmtExtensions(
    JFlex,
)

class JinjaExtensions : FmtExtensions(
    Jinja,
)

class Json5Extensions : FmtExtensions(
    Json5,
)

class JustExtensions : FmtExtensions(
    Just,
)

class KdlExtensions : FmtExtensions(
    Kdl,
)

class LogExtensions : FmtExtensions(
    Log,
)

class MakeExtensions : FmtExtensions(
    Make,
)

class MermaidExtensions : FmtExtensions(
    Mermaid,
)

class MustacheExtensions : FmtExtensions(
    Mustache,
)

class PropertiesExtensions : FmtExtensions(
    Properties,
)

class RegoExtensions : FmtExtensions(
    Rego,
)

class SassExtensions : FmtExtensions(
    Sass,
)

class ScssExtensions : FmtExtensions(
    Scss,
)

class SqlExtensions : FmtExtensions(
    Sql,
)

class TomlExtensions : FmtExtensions(
    Toml,
)

class YamlExtensions : FmtExtensions(
    Yaml,
)

object ArbFileType : FmtFileType(
    ArbLanguage,
    AllIcons.FileTypes.Json,
)

object ArbLanguage : FmtLanguage(
    Arb,
)

object BnfFileType : FmtFileType(
    BnfLanguage,
)

object BnfLanguage : FmtLanguage(
    Bnf,
)

object BrunoFileType : FmtFileType(
    BrunoLanguage,
    AllIcons.FileTypes.Http,
)

object BrunoLanguage : FmtLanguage(
    Bruno,
)

object CodeownersFileType : FmtFileType(
    CodeownersLanguage,
    AllIcons.FileTypes.Config,
)

object CodeownersLanguage : FmtLanguage(
    Codeowners,
)

object CssFileType : FmtFileType(
    CssLanguage,
    AllIcons.FileTypes.Css,
)

object CssLanguage : FmtLanguage(
    Css,
)

object CsvFileType : FmtFileType(
    CsvLanguage,
    AllIcons.FileTypes.Csv,
)

object CsvLanguage : FmtLanguage(
    Csv,
)

object D2FileType : FmtFileType(
    D2Language,
    AllIcons.FileTypes.Diagram,
)

object D2Language : FmtLanguage(
    D2,
)

object DockerfileFileType : FmtFileType(
    DockerfileLanguage,
    AllIcons.FileTypes.Docker,
)

object DockerfileLanguage : FmtLanguage(
    Dockerfile,
)

object EnvFileType : FmtFileType(
    EnvLanguage,
    AllIcons.FileTypes.Config,
)

object EnvLanguage : FmtLanguage(
    Env,
)

object FishFileType : FmtFileType(
    FishLanguage,
)

object FishLanguage : FmtLanguage(
    Fish,
)

object GherkinFileType : FmtFileType(
    GherkinLanguage,
)

object GherkinLanguage : FmtLanguage(
    Gherkin,
)

object HandlebarsFileType : FmtFileType(
    HandlebarsLanguage,
    AllIcons.FileTypes.Html,
)

object HandlebarsLanguage : FmtLanguage(
    Handlebars,
)

object HclFileType : FmtFileType(
    HclLanguage,
    AllIcons.FileTypes.Terraform,
)

object HclLanguage : FmtLanguage(
    Hcl,
)

object HoconFileType : FmtFileType(
    HoconLanguage,
    AllIcons.FileTypes.Config,
)

object HoconLanguage : FmtLanguage(
    Hocon,
)

object IgnoreFileType : FmtFileType(
    IgnoreLanguage,
    AllIcons.FileTypes.Gitignore,
)

object IgnoreLanguage : FmtLanguage(
    Ignore,
)

object IniFileType : FmtFileType(
    IniLanguage,
    AllIcons.FileTypes.Config,
)

object IniLanguage : FmtLanguage(
    Ini,
)

object JFlexFileType : FmtFileType(
    JFlexLanguage,
)

object JFlexLanguage : FmtLanguage(
    JFlex,
)

object JinjaFileType : FmtFileType(
    JinjaLanguage,
)

object JinjaLanguage : FmtLanguage(
    Jinja,
)

object Json5FileType : FmtFileType(
    Json5Language,
    AllIcons.FileTypes.Json,
)

object Json5Language : FmtLanguage(
    Json5,
)

object JustFileType : FmtFileType(
    JustLanguage,
)

object JustLanguage : FmtLanguage(
    Just,
)

object KdlFileType : FmtFileType(
    KdlLanguage,
    AllIcons.FileTypes.Config,
)

object KdlLanguage : FmtLanguage(
    Kdl,
)

object LogFileType : FmtFileType(
    LogLanguage,
)

object LogLanguage : FmtLanguage(
    Log,
)

object MakeFileType : FmtFileType(
    MakeLanguage,
)

object MakeLanguage : FmtLanguage(
    Make,
)

object MermaidFileType : FmtFileType(
    MermaidLanguage,
    AllIcons.FileTypes.Diagram,
)

object MermaidLanguage : FmtLanguage(
    Mermaid,
)

object MustacheFileType : FmtFileType(
    MustacheLanguage,
    AllIcons.FileTypes.Html,
)

object MustacheLanguage : FmtLanguage(
    Mustache,
)

object PropertiesFileType : FmtFileType(
    PropertiesLanguage,
    AllIcons.FileTypes.Properties,
)

object PropertiesLanguage : FmtLanguage(
    Properties,
)

object RegoFileType : FmtFileType(
    RegoLanguage,
)

object RegoLanguage : FmtLanguage(
    Rego,
)

object SassFileType : FmtFileType(
    SassLanguage,
    AllIcons.FileTypes.Css,
)

object SassLanguage : FmtLanguage(
    Sass,
)

object ScssFileType : FmtFileType(
    ScssLanguage,
    AllIcons.FileTypes.Css,
)

object ScssLanguage : FmtLanguage(
    Scss,
)

object SqlFileType : FmtFileType(
    SqlLanguage,
    AllIcons.FileTypes.Sql,
)

object SqlLanguage : FmtLanguage(
    Sql,
)

object TomlFileType : FmtFileType(
    TomlLanguage,
    AllIcons.FileTypes.Toml,
)

object TomlLanguage : FmtLanguage(
    Toml,
)

object YamlFileType : FmtFileType(
    YamlLanguage,
    AllIcons.FileTypes.Yaml,
)

object YamlLanguage : FmtLanguage(
    Yaml,
)
