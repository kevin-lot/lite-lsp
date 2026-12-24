// One line per extension point and format (the platform instantiates them by class name).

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

val ALL_FILE_TYPES: List<FmtFileType> by lazy {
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
}

val FMT_LANGUAGES: Map<FormatId, FmtLanguage> by lazy {
    listOf(
        TomlLanguage,
        YamlLanguage,
        KdlLanguage,
        IniLanguage,
        EnvLanguage,
        Json5Language,
        CsvLanguage,
        SqlLanguage,
        HoconLanguage,
        DockerfileLanguage,
        CssLanguage,
        ScssLanguage,
        SassLanguage,
        IgnoreLanguage,
        MakeLanguage,
        JustLanguage,
        HclLanguage,
        FishLanguage,
        BrunoLanguage,
        CodeownersLanguage,
        D2Language,
        GherkinLanguage,
        HandlebarsLanguage,
        JFlexLanguage,
        JinjaLanguage,
        MermaidLanguage,
        MustacheLanguage,
        PropertiesLanguage,
        RegoLanguage,
        ArbLanguage,
        LogLanguage,
        BnfLanguage,
    )
        .associateBy { FormatId(it.id.removePrefix("Lite")) }
}

/** The file type of each format (by format), for lookups by type. */
val FMT_FILE_TYPES: Map<Format, FmtFileType> by lazy { ALL_FILE_TYPES.associateBy { it.format } }

class ArbBraceMatcher : FmtBraceMatcher(
    Arb,
)

class ArbFindUsagesProvider : FmtFindUsagesProvider(
    Arb,
)

class ArbHighlighterFactory : FmtHighlighterFactory(
    Arb,
)

class ArbParserDefinition : FmtParserDefinition(
    Arb,
)

class BnfBraceMatcher : FmtBraceMatcher(
    Bnf,
)

class BnfCommenter : FmtCommenter(
    Bnf,
)

class BnfFindUsagesProvider : FmtFindUsagesProvider(
    Bnf,
)

class BnfHighlighterFactory : FmtHighlighterFactory(
    Bnf,
)

class BnfParserDefinition : FmtParserDefinition(
    Bnf,
)

class BrunoBraceMatcher : FmtBraceMatcher(
    Bruno,
)

class BrunoCommenter : FmtCommenter(
    Bruno,
)

class BrunoFindUsagesProvider : FmtFindUsagesProvider(
    Bruno,
)

class BrunoHighlighterFactory : FmtHighlighterFactory(
    Bruno,
)

class BrunoParserDefinition : FmtParserDefinition(
    Bruno,
)

class CodeownersBraceMatcher : FmtBraceMatcher(
    Codeowners,
)

class CodeownersCommenter : FmtCommenter(
    Codeowners,
)

class CodeownersFindUsagesProvider : FmtFindUsagesProvider(
    Codeowners,
)

class CodeownersHighlighterFactory : FmtHighlighterFactory(
    Codeowners,
)

class CodeownersParserDefinition : FmtParserDefinition(
    Codeowners,
)

class CssBraceMatcher : FmtBraceMatcher(
    Css,
)

class CssCommenter : FmtCommenter(
    Css,
)

class CssFindUsagesProvider : FmtFindUsagesProvider(
    Css,
)

class CssHighlighterFactory : FmtHighlighterFactory(
    Css,
)

class CssParserDefinition : FmtParserDefinition(
    Css,
)

class CsvBraceMatcher : FmtBraceMatcher(
    Csv,
)

class CsvCommenter : FmtCommenter(
    Csv,
)

class CsvHighlighterFactory : FmtHighlighterFactory(
    Csv,
)

class CsvParserDefinition : FmtParserDefinition(
    Csv,
)

class D2BraceMatcher : FmtBraceMatcher(
    D2,
)

class D2Commenter : FmtCommenter(
    D2,
)

class D2FindUsagesProvider : FmtFindUsagesProvider(
    D2,
)

class D2HighlighterFactory : FmtHighlighterFactory(
    D2,
)

class D2ParserDefinition : FmtParserDefinition(
    D2,
)

class DockerfileBraceMatcher : FmtBraceMatcher(
    Dockerfile,
)

class DockerfileCommenter : FmtCommenter(
    Dockerfile,
)

class DockerfileFindUsagesProvider : FmtFindUsagesProvider(
    Dockerfile,
)

class DockerfileHighlighterFactory : FmtHighlighterFactory(
    Dockerfile,
)

class DockerfileParserDefinition : FmtParserDefinition(
    Dockerfile,
)

class EnvBraceMatcher : FmtBraceMatcher(
    Env,
)

class EnvCommenter : FmtCommenter(
    Env,
)

class EnvFindUsagesProvider : FmtFindUsagesProvider(
    Env,
)

class EnvHighlighterFactory : FmtHighlighterFactory(
    Env,
)

class EnvParserDefinition : FmtParserDefinition(
    Env,
)

class FishBraceMatcher : FmtBraceMatcher(
    Fish,
)

class FishCommenter : FmtCommenter(
    Fish,
)

class FishFindUsagesProvider : FmtFindUsagesProvider(
    Fish,
)

class FishHighlighterFactory : FmtHighlighterFactory(
    Fish,
)

class FishParserDefinition : FmtParserDefinition(
    Fish,
)

class GherkinBraceMatcher : FmtBraceMatcher(
    Gherkin,
)

class GherkinCommenter : FmtCommenter(
    Gherkin,
)

class GherkinFindUsagesProvider : FmtFindUsagesProvider(
    Gherkin,
)

class GherkinHighlighterFactory : FmtHighlighterFactory(
    Gherkin,
)

class GherkinParserDefinition : FmtParserDefinition(
    Gherkin,
)

class HandlebarsBraceMatcher : FmtBraceMatcher(
    Handlebars,
)

class HandlebarsCommenter : FmtCommenter(
    Handlebars,
)

class HandlebarsFindUsagesProvider : FmtFindUsagesProvider(
    Handlebars,
)

class HandlebarsHighlighterFactory : FmtHighlighterFactory(
    Handlebars,
)

class HandlebarsParserDefinition : FmtParserDefinition(
    Handlebars,
)

class HclBraceMatcher : FmtBraceMatcher(
    Hcl,
)

class HclCommenter : FmtCommenter(
    Hcl,
)

class HclFindUsagesProvider : FmtFindUsagesProvider(
    Hcl,
)

class HclHighlighterFactory : FmtHighlighterFactory(
    Hcl,
)

class HclParserDefinition : FmtParserDefinition(
    Hcl,
)

class HoconBraceMatcher : FmtBraceMatcher(
    Hocon,
)

class HoconCommenter : FmtCommenter(
    Hocon,
)

class HoconFindUsagesProvider : FmtFindUsagesProvider(
    Hocon,
)

class HoconHighlighterFactory : FmtHighlighterFactory(
    Hocon,
)

class HoconParserDefinition : FmtParserDefinition(
    Hocon,
)

class IgnoreBraceMatcher : FmtBraceMatcher(
    Ignore,
)

class IgnoreCommenter : FmtCommenter(
    Ignore,
)

class IgnoreFindUsagesProvider : FmtFindUsagesProvider(
    Ignore,
)

class IgnoreHighlighterFactory : FmtHighlighterFactory(
    Ignore,
)

class IgnoreParserDefinition : FmtParserDefinition(
    Ignore,
)

class IniBraceMatcher : FmtBraceMatcher(
    Ini,
)

class IniCommenter : FmtCommenter(
    Ini,
)

class IniHighlighterFactory : FmtHighlighterFactory(
    Ini,
)

class IniParserDefinition : FmtParserDefinition(
    Ini,
)

class JFlexBraceMatcher : FmtBraceMatcher(
    JFlex,
)

class JFlexCommenter : FmtCommenter(
    JFlex,
)

class JFlexFindUsagesProvider : FmtFindUsagesProvider(
    JFlex,
)

class JFlexHighlighterFactory : FmtHighlighterFactory(
    JFlex,
)

class JFlexParserDefinition : FmtParserDefinition(
    JFlex,
)

class JinjaBraceMatcher : FmtBraceMatcher(
    Jinja,
)

class JinjaCommenter : FmtCommenter(
    Jinja,
)

class JinjaFindUsagesProvider : FmtFindUsagesProvider(
    Jinja,
)

class JinjaParserDefinition : FmtParserDefinition(
    Jinja,
)

class Json5BraceMatcher : FmtBraceMatcher(
    Json5,
)

class Json5Commenter : FmtCommenter(
    Json5,
)

class Json5HighlighterFactory : FmtHighlighterFactory(
    Json5,
)

class Json5ParserDefinition : FmtParserDefinition(
    Json5,
)

class JustBraceMatcher : FmtBraceMatcher(
    Just,
)

class JustCommenter : FmtCommenter(
    Just,
)

class JustFindUsagesProvider : FmtFindUsagesProvider(
    Just,
)

class JustHighlighterFactory : FmtHighlighterFactory(
    Just,
)

class JustParserDefinition : FmtParserDefinition(
    Just,
)

class KdlBraceMatcher : FmtBraceMatcher(
    Kdl,
)

class KdlCommenter : FmtCommenter(
    Kdl,
)

class KdlHighlighterFactory : FmtHighlighterFactory(
    Kdl,
)

class KdlParserDefinition : FmtParserDefinition(
    Kdl,
)

class LogHighlighterFactory : FmtHighlighterFactory(
    Log,
)

class LogParserDefinition : FmtParserDefinition(
    Log,
)

class MakeBraceMatcher : FmtBraceMatcher(
    Make,
)

class MakeCommenter : FmtCommenter(
    Make,
)

class MakeFindUsagesProvider : FmtFindUsagesProvider(
    Make,
)

class MakeHighlighterFactory : FmtHighlighterFactory(
    Make,
)

class MakeParserDefinition : FmtParserDefinition(
    Make,
)

class MermaidBraceMatcher : FmtBraceMatcher(
    Mermaid,
)

class MermaidCommenter : FmtCommenter(
    Mermaid,
)

class MermaidFindUsagesProvider : FmtFindUsagesProvider(
    Mermaid,
)

class MermaidHighlighterFactory : FmtHighlighterFactory(
    Mermaid,
)

class MermaidParserDefinition : FmtParserDefinition(
    Mermaid,
)

class MustacheBraceMatcher : FmtBraceMatcher(
    Mustache,
)

class MustacheCommenter : FmtCommenter(
    Mustache,
)

class MustacheFindUsagesProvider : FmtFindUsagesProvider(
    Mustache,
)

class MustacheHighlighterFactory : FmtHighlighterFactory(
    Mustache,
)

class MustacheParserDefinition : FmtParserDefinition(
    Mustache,
)

class PropertiesBraceMatcher : FmtBraceMatcher(
    Properties,
)

class PropertiesCommenter : FmtCommenter(
    Properties,
)

class PropertiesFindUsagesProvider : FmtFindUsagesProvider(
    Properties,
)

class PropertiesHighlighterFactory : FmtHighlighterFactory(
    Properties,
)

class PropertiesParserDefinition : FmtParserDefinition(
    Properties,
)

class RegoBraceMatcher : FmtBraceMatcher(
    Rego,
)

class RegoCommenter : FmtCommenter(
    Rego,
)

class RegoFindUsagesProvider : FmtFindUsagesProvider(
    Rego,
)

class RegoHighlighterFactory : FmtHighlighterFactory(
    Rego,
)

class RegoParserDefinition : FmtParserDefinition(
    Rego,
)

class SassBraceMatcher : FmtBraceMatcher(
    Sass,
)

class SassCommenter : FmtCommenter(
    Sass,
)

class SassFindUsagesProvider : FmtFindUsagesProvider(
    Sass,
)

class SassHighlighterFactory : FmtHighlighterFactory(
    Sass,
)

class SassParserDefinition : FmtParserDefinition(
    Sass,
)

class ScssBraceMatcher : FmtBraceMatcher(
    Scss,
)

class ScssCommenter : FmtCommenter(
    Scss,
)

class ScssFindUsagesProvider : FmtFindUsagesProvider(
    Scss,
)

class ScssHighlighterFactory : FmtHighlighterFactory(
    Scss,
)

class ScssParserDefinition : FmtParserDefinition(
    Scss,
)

class SqlBraceMatcher : FmtBraceMatcher(
    Sql,
)

class SqlCommenter : FmtCommenter(
    Sql,
)

class SqlHighlighterFactory : FmtHighlighterFactory(
    Sql,
)

class SqlParserDefinition : FmtParserDefinition(
    Sql,
)

class TomlBraceMatcher : FmtBraceMatcher(
    Toml,
)

class TomlCommenter : FmtCommenter(
    Toml,
)

class TomlFindUsagesProvider : FmtFindUsagesProvider(
    Toml,
)

class TomlHighlighterFactory : FmtHighlighterFactory(
    Toml,
)

class TomlParserDefinition : FmtParserDefinition(
    Toml,
)

class YamlBraceMatcher : FmtBraceMatcher(
    Yaml,
)

class YamlCommenter : FmtCommenter(
    Yaml,
)

class YamlFindUsagesProvider : FmtFindUsagesProvider(
    Yaml,
)

class YamlHighlighterFactory : FmtHighlighterFactory(
    Yaml,
)

class YamlParserDefinition : FmtParserDefinition(
    Yaml,
)

object ArbFileType : FmtFileType(
    Arb,
    AllIcons.FileTypes.Json,
)

object ArbLanguage : FmtLanguage(
    FormatId("Arb"),
    "ARB",
)

object BnfFileType : FmtFileType(
    Bnf,
)

object BnfLanguage : FmtLanguage(
    FormatId("Bnf"),
    "Grammar-Kit BNF",
)

object BrunoFileType : FmtFileType(
    Bruno,
    AllIcons.FileTypes.Http,
)

object BrunoLanguage : FmtLanguage(
    FormatId("Bruno"),
    "Bruno",
)

object CodeownersFileType : FmtFileType(
    Codeowners,
    AllIcons.FileTypes.Config,
)

object CodeownersLanguage : FmtLanguage(
    FormatId("Codeowners"),
    "CODEOWNERS",
)

object CssFileType : FmtFileType(
    Css,
    AllIcons.FileTypes.Css,
)

object CssLanguage : FmtLanguage(
    FormatId("Css"),
    "CSS",
)

object CsvFileType : FmtFileType(
    Csv,
    AllIcons.FileTypes.Csv,
)

object CsvLanguage : FmtLanguage(
    FormatId("Csv"),
    "CSV",
)

object D2FileType : FmtFileType(
    D2,
    AllIcons.FileTypes.Diagram,
)

object D2Language : FmtLanguage(
    FormatId("D2"),
    "D2",
)

object DockerfileFileType : FmtFileType(
    Dockerfile,
    AllIcons.FileTypes.Docker,
)

object DockerfileLanguage : FmtLanguage(
    FormatId("Dockerfile"),
    "Dockerfile",
)

object EnvFileType : FmtFileType(
    Env,
    AllIcons.FileTypes.Config,
)

object EnvLanguage : FmtLanguage(
    FormatId("Env"),
    "Dotenv",
)

object FishFileType : FmtFileType(
    Fish,
)

object FishLanguage : FmtLanguage(
    FormatId("Fish"),
    "fish",
)

object GherkinFileType : FmtFileType(
    Gherkin,
)

object GherkinLanguage : FmtLanguage(
    FormatId("Gherkin"),
    "Gherkin",
)

object HandlebarsFileType : FmtFileType(
    Handlebars,
    AllIcons.FileTypes.Html,
)

object HandlebarsLanguage : FmtLanguage(
    FormatId("Handlebars"),
    "Handlebars",
)

object HclFileType : FmtFileType(
    Hcl,
    AllIcons.FileTypes.Terraform,
)

object HclLanguage : FmtLanguage(
    FormatId("Hcl"),
    "HCL",
)

object HoconFileType : FmtFileType(
    Hocon,
    AllIcons.FileTypes.Config,
)

object HoconLanguage : FmtLanguage(
    FormatId("Hocon"),
    "HOCON",
)

object IgnoreFileType : FmtFileType(
    Ignore,
    AllIcons.FileTypes.Gitignore,
)

object IgnoreLanguage : FmtLanguage(
    FormatId("Ignore"),
    "Ignore",
)

object IniFileType : FmtFileType(
    Ini,
    AllIcons.FileTypes.Config,
)

object IniLanguage : FmtLanguage(
    FormatId("Ini"),
    "INI",
)

object JFlexFileType : FmtFileType(
    JFlex,
)

object JFlexLanguage : FmtLanguage(
    FormatId("JFlex"),
    "JFlex",
)

object JinjaFileType : FmtFileType(
    Jinja,
)

object JinjaLanguage : FmtLanguage(
    FormatId("Jinja"),
    "Jinja2",
)

object Json5FileType : FmtFileType(
    Json5,
    AllIcons.FileTypes.Json,
)

object Json5Language : FmtLanguage(
    FormatId("Json5"),
    "JSON5",
)

object JustFileType : FmtFileType(
    Just,
)

object JustLanguage : FmtLanguage(
    FormatId("Just"),
    "Just",
)

object KdlFileType : FmtFileType(
    Kdl,
    AllIcons.FileTypes.Config,
)

object KdlLanguage : FmtLanguage(
    FormatId("Kdl"),
    "KDL",
)

object LogFileType : FmtFileType(
    Log,
)

object LogLanguage : FmtLanguage(
    FormatId("Log"),
    "Log",
)

object MakeFileType : FmtFileType(
    Make,
)

object MakeLanguage : FmtLanguage(
    FormatId("Make"),
    "Makefile",
)

object MermaidFileType : FmtFileType(
    Mermaid,
    AllIcons.FileTypes.Diagram,
)

object MermaidLanguage : FmtLanguage(
    FormatId("Mermaid"),
    "Mermaid",
)

object MustacheFileType : FmtFileType(
    Mustache,
    AllIcons.FileTypes.Html,
)

object MustacheLanguage : FmtLanguage(
    FormatId("Mustache"),
    "Mustache",
)

object PropertiesFileType : FmtFileType(
    Properties,
    AllIcons.FileTypes.Properties,
)

object PropertiesLanguage : FmtLanguage(
    FormatId("Properties"),
    "Properties",
)

object RegoFileType : FmtFileType(
    Rego,
)

object RegoLanguage : FmtLanguage(
    FormatId("Rego"),
    "Rego",
)

object SassFileType : FmtFileType(
    Sass,
    AllIcons.FileTypes.Css,
)

object SassLanguage : FmtLanguage(
    FormatId("Sass"),
    "Sass",
)

object ScssFileType : FmtFileType(
    Scss,
    AllIcons.FileTypes.Css,
)

object ScssLanguage : FmtLanguage(
    FormatId("Scss"),
    "SCSS",
)

object SqlFileType : FmtFileType(
    Sql,
    AllIcons.FileTypes.Sql,
)

object SqlLanguage : FmtLanguage(
    FormatId("Sql"),
    "SQL",
)

object TomlFileType : FmtFileType(
    Toml,
    AllIcons.FileTypes.Toml,
)

object TomlLanguage : FmtLanguage(
    FormatId("Toml"),
    "TOML",
)

object YamlFileType : FmtFileType(
    Yaml,
    AllIcons.FileTypes.Yaml,
)

object YamlLanguage : FmtLanguage(
    FormatId("Yaml"),
    "YAML",
)
