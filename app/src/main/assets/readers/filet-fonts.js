// Two fonts of our own for Office files: a phone has neither Calibri nor Cambria, and in another font every line
// and page breaks somewhere else. These are exactly as wide, letter for letter.
const STYLES = [['Regular', '400', 'normal'], ['Bold', '700', 'normal'], ['Italic', '400', 'italic'], ['BoldItalic', '700', 'italic']]

/** What an engine is given: [fontFiles] is its own way of taking fonts. A font in the document itself comes first. */
export const office = fontFiles => [fontFiles({
  faces: ['Carlito', 'Caladea'].flatMap(family => STYLES.map(([name, weight, style]) => ({ family, weight, style, url: new URL(`./${family.toLowerCase()}/${family}-${name}.ttf`, import.meta.url).href }))),
  substitutions: [{ for: 'Calibri', use: 'Carlito' }, { for: 'Cambria', use: 'Caladea' }],
})]
