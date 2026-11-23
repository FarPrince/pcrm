# Design research: patterns from well-designed Android apps

Gathered 23 Nov 2026 to find ideas for PCRM's phone app and for the
[material-3-expressive-qt](https://github.com/FarPrince/material-3-expressive-qt) guide.
Items marked *(sourced)* come from an article that was read. Items marked *(known)* come from
knowledge of the Compose APIs and were not checked against a source. Several sites (m3.material.io,
Android Developers guide pages and some open-source repositories) could not be fetched.

Already done in PCRM, so not listed below:
- motion springs, fade-through between tabs, animated lists and predictive back;
- shapes that change when pressed, connected button groups and the corner scale;
- the collapsing top bar, outlined and filled tab icons, and the shrinking button;
- emphasized type, real buttons and empty-state shapes.

## Patterns worth adopting, highest value first

1. **Sticky section headers with counts on Pending** ("Overdue", "Due this week", "Later") *(known)*.
   - Tint the Overdue header with the error colour and show a count at its end.
   - Compose: `stickyHeader {}` in the `LazyColumn`.
2. **Floating toolbar on the contact screen** *(sourced:
   [9to5Google, toolbars](https://9to5google.com/2025/05/18/material-3-expressive-toolbars/))*.
   - Put Call, Message and Log contact in a `HorizontalFloatingToolbar` with the button attached.
   - Hide it while scrolling down, with `floatingToolbarVerticalNestedScroll`.
   - Google advises against pairing a toolbar with a bottom navigation bar, so use it on screens opened from Home only.
3. **A button that opens a menu of quick adds** *(sourced: Calendar,
   [9to5Google](https://9to5google.com/2025/11/17/google-material-3-expressive-redesign/))*.
   - The Log contact button opens a menu: Log contact, I need to reply, Plan a call or hangout.
   - Compose: `FloatingActionButtonMenu`, `ToggleFloatingActionButton`.
4. **Search bar in the top bar on People** *(sourced: Gmail, Keep, Phone)*.
   - A thick pill-shaped field, with controls such as Settings outside it.
   - The search results use the same rows as the main list.
   - Compose: `AppBarWithSearch` and `ExpandedFullScreenSearchBar`.
5. **Split button for Done and Snooze** *(known)*.
   - The Open / Done / Snooze / Dismiss row shrinks to one Done button with a menu half for the snooze lengths.
   - Compose: `SplitButtonLayout`.
6. **Swipe feedback as a growing pill** *(sourced: Gmail)*.
   - Behind a Pending row, a pill with the action's icon grows as the swipe nears the point where it counts.
   - A haptic tick marks that point. Undo follows every swipe that removes a row.
7. **"Due soon" carousel** *(sourced: starred contacts in Phone and the carousel in Files,
   [9to5Google, Phone](https://9to5google.com/2025/08/21/google-phone-material-3-expressive-redesign/))*.
   - A strip of avatars at the top of Recent or Pending, using `HorizontalUncontainedCarousel`.
8. **Fewer tabs** *(sourced: Phone merged Favorites and Recents into one Home tab)*.
   - Recent and Pending could become one Home tab.
9. **Expressive loading indicators** *(known)*.
   - `ContainedLoadingIndicator` and `LinearWavyProgressIndicator` for sync, contact import and restores.
   - Pull to refresh on Recent via `PullToRefreshBox(indicator = …)`.
10. **Actions where you already are** *(known)*. These show names and timing only, never message text.
    - Notification actions: Open, Done and Snooze.
    - Grouped reminder notifications.
    - Launcher shortcuts to the people you contact most.
    - A Quick Settings tile for "who is overdue".
11. **Overdue as a scale** *(known)*.
    - Move from the tier colour to tertiary to the error container as someone slips further behind.
    - Always say it in words too ("3 days late"), and optionally show a thin wavy bar along the cadence.
12. **Varied avatar shapes** *(known)*.
    - Pick a shape for each person from `MaterialShapes`, the same one every time, so lists are easier to scan.
    - Phone and Contacts keep plain circles.

## Candidate rules for material-3-expressive-qt

These generalise beyond Android and are not in the guide yet:

- **Contain, then segment.** Rows sit in rounded containers. The first and last rows in a group get the
  large corner, and the inner corners stay small, with 2px gaps. Group by meaning, not decoration.
- **A row's highlight follows its shape.** Hover and press tints use the row's own corners, so the first row
  never shows a square tint.
- **Floating toolbars hold the current screen's actions; docked bars hold app-wide ones.** Never stack a toolbar on a navigation bar.
- **Search is a pill, with its neighbours outside it.** Menu and profile controls sit beside the field, not
  inside it. Results reuse the main list's rows.
- **Split an action from its variants.** When one action comes in a few versions (snooze lengths), use a
  two-part button instead of a row of equal buttons.
- **A swipe is a shortcut, never the only way.** Every swipe action also exists as a button or menu item. On
  the desktop, use actions revealed on hover plus a context menu.
- **Quick actions that remove something get Undo, not a confirmation.**
- **Show severity as a scale.** Step through container colours (neutral, tertiary, error) and say it in words; never rely on colour alone.
- **Pinned section headers with counts** are the default way to group a list longer than about 15 rows.
- **Three or four destinations.** Merge destinations that show the same things in different states.
