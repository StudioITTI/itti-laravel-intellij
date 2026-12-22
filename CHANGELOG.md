<!-- Keep a Changelog guide -> https://keepachangelog.com -->

# itti-laravel-intellij Changelog

## [Unreleased]

### Added

- Ctrl+click on a key in a lang file (PHP or JSON) goes to the same key in the other locales

## [0.2.1] - 2026-12-21

### Changed

- Supports PhpStorm 2026.2 (built against 2026.2.5, verified against 2026.2.5 and 2026.3)

## [0.2.0] - 2026-12-17

Implements SPEC 1.3 — checked against laravel-main `958e40f0` and multi-tenant-modules `f76a4c36`.

### Added

- List variants: fields under `lists.<name>` in ListSchema.yaml are resolved and checked like `list`
- A list embed's `columns` resolve against the embedded resource's model
- `rel.create` resolves to its resource
- `protected ?string $listVariant` in a controller resolves to its `lists.<name>` key, with completion and an unknown-variant warning
- Layout conditions (`when`, `whenAny`, `whenNot`, `whenEmpty`): their keys are fields (relative to a repeater's item inside one), their values complete from the field's `options`; in schema YAML and block layouts
- `module:` gates resolve to `config/modules.php`, with completion and an unknown-module warning

### Fixed

- No false field warnings on condition values or inside a list embed (`sort: {field: asc}`)
- Columns of a table created under a `config()` name (`Schema::create(config('…', 'countries'), …)`)

## [0.1.1] - 2026-12-09

### Fixed

- Field completion and checks for a `colspan`'s `item` in schema and block layouts; only a repeater's `item` names fields relative to the item

## [0.1.0] - 2026-11-23

### Added

- Translation keys in schema YAML, PHP `*Key` arrays and `t()` calls: navigation per segment and locale, completion, unknown / missing-locale warnings, an Alt+Enter fix that adds the key
- Field names and `rel:` paths in Model/List/EditSchema YAML, resolved through relations to columns, schema fields and accessors
- Slots, `list:`, `tabTitle` and repeater checks in schema layouts
- Config registries: navigation routes, Blade views and partials, block layouts, `html-preset`, mail templates and placeholders, `#[Restricted]` permissions
- `mdi-…` icons with gutter previews and completion
- Gutter navigation across a domain's model, controller, schemas, pages and route
- Find usages and rename from relations, accessors, lang keys, columns, placeholders, schema keys and slots

[Unreleased]: https://github.com/StudioITTI/itti-laravel-intellij/compare/v0.2.1...HEAD
[0.2.1]: https://github.com/StudioITTI/itti-laravel-intellij/compare/v0.2.0...v0.2.1
[0.2.0]: https://github.com/StudioITTI/itti-laravel-intellij/compare/v0.1.1...v0.2.0
[0.1.1]: https://github.com/StudioITTI/itti-laravel-intellij/compare/v0.1.0...v0.1.1
[0.1.0]: https://github.com/StudioITTI/itti-laravel-intellij/commits/v0.1.0
