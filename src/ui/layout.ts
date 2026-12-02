// Responsive window size classes for phones, foldables, and tablets (Pad / iPad).
//
// Compact (< 600 dp) keeps the phone layout untouched. Medium & Expanded (>= 600 dp)
// switch Android from a stretched bottom bar to a left Material 3 Navigation Rail /
// Sidebar, constrain single-column forms, and unlock multi-column grids.

import { useWindowDimensions } from 'react-native';

import { isIOS } from './theme';

export const COMPACT_MAX = 600;
export const PAGE_MAX_WIDTH = 740;
export const WIDE_MAX_WIDTH = 1120;

export type LayoutInfo = {
  width: number;
  height: number;
  /** Window >= 600 dp (tablet, iPad, or unfolded foldable). */
  tablet: boolean;
  /** Android tablet/foldable shows a left navigation rail instead of bottom bar. */
  showRail: boolean;
  /** Wide landscape Android tablet (>= 1020 dp) uses a labeled sidebar rail. */
  railExpanded: boolean;
  railWidth: number;
  /** Available width inside the page pane (excluding the Android rail). */
  contentWidth: number;
  /** Dashboard, Subscriptions, Per-App 2-column breakpoint (portrait & landscape Pad). */
  twoPane: boolean;
  /** Settings & Rules 2-column breakpoint (landscape Pad / large tablet). */
  wideTwoPane: boolean;
  /** Node grid columns on Proxies: 1 on phone, 2 on portrait Pad, 3 on landscape Pad. */
  proxyColumns: 1 | 2 | 3;
  /** Horizontal page margin. */
  gutter: number;
};

export function useLayout(): LayoutInfo {
  const { width, height } = useWindowDimensions();
  const tablet = width >= COMPACT_MAX;
  const showRail = !isIOS && tablet;
  const railExpanded = showRail && width >= 1020;
  const railWidth = !showRail ? 0 : railExpanded ? 212 : 88;
  const contentWidth = Math.max(320, width - railWidth);
  const twoPane = tablet && contentWidth >= 660;
  const wideTwoPane = tablet && contentWidth >= 760;
  const proxyColumns: 1 | 2 | 3 = contentWidth >= 960 ? 3 : contentWidth >= 620 ? 2 : 1;
  const gutter = tablet ? 24 : 16;

  return {
    width,
    height,
    tablet,
    showRail,
    railExpanded,
    railWidth,
    contentWidth,
    twoPane,
    wideTwoPane,
    proxyColumns,
    gutter,
  };
}
