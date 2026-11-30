package com.kei.pulse.overlay

/**
 * Where a Quick Access PERFORMANCE action must go to take effect NOW. Pure + truth-table-tested; the
 * service executes the route.
 *
 * The bug this exists to stop coming back (field report 2026-11-12, Odin 3): "I can't swap to AutoTDP from
 * the Quick Access menu if a game starts in Custom." A game with NO profile that follows a global power tier
 * is not BOUND — PULSE isn't tuning it, the tier is simply the ambient device state — so `boundPackage` is
 * null. The service saved the new per-game profile and then only applied it `if (pkg == boundPackage)`, so
 * the pick sat unused until the user left the game and came back. Every per-game mode pick and value edit on
 * such a game was a silent no-op.
 */
object QuickAccessDispatch {

    enum class Route {
        /** Not a per-app performance action — the caller's other branches handle it. */
        NotPerApp,

        /** "All games" scope: edit the global default. */
        Global,

        /** No foreground game to apply to. */
        NoTarget,

        /** The game is already bound: apply the edit to the RUNNING session (`applyLiveEdit`). */
        LiveEdit,

        /**
         * The game is NOT bound (it follows a global tier): run the foreground BIND path for it now, which
         * reads the profile just saved, takes the pre-game snapshot and starts the session.
         */
        Bind,
    }

    fun route(action: QuickAccessAction, perGameScope: Boolean, pkg: String?, boundPackage: String?): Route = when {
        !QuickAccessPerApp.isPerAppAction(action) -> Route.NotPerApp
        QuickAccessScope.routesGlobal(action, perGameScope) -> Route.Global
        pkg == null -> Route.NoTarget
        pkg == boundPackage -> Route.LiveEdit
        else -> Route.Bind
    }
}
