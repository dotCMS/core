/**
 * How the UVE palette lays out content types: `grid` shows cards, `list` shows compact rows.
 */
export type DotPaletteViewMode = 'grid' | 'list';

/**
 * How the UVE palette sorts content types.
 */
export interface DotPaletteSortOption {
    /** Sort by name, or by how often the content type is used. */
    orderby: 'name' | 'usage';
    /** Ascending or descending order. */
    direction: 'ASC' | 'DESC';
}

/**
 * The sort the UVE palette uses until the user picks another one: by name, A to Z.
 */
export const DEFAULT_PALETTE_SORT: DotPaletteSortOption = {
    orderby: 'name',
    direction: 'ASC'
};
