import "./fonts.css";
import "./styles.css";
import { QueryClientProvider, useQuery } from "@tanstack/react-query";
import {
  createRootRoute,
  createRoute,
  createRouter,
  RouterProvider,
} from "@tanstack/react-router";
import { StrictMode } from "react";
import { createRoot } from "react-dom/client";
import { AccountsPage } from "./features/accounts/accounts-page";
import { PasswordGate } from "./features/auth/password-gate";
import { forgetPerson, forgetSession } from "./features/auth/session-cache";
import { SignIn } from "./features/auth/sign-in";
import { BudgetsPage } from "./features/budgets/budgets-page";
import { CategoriesPage } from "./features/categories/categories-page";
import { ClientsPage } from "./features/clients/clients-page";
import { CurrenciesPage } from "./features/currencies/currencies-page";
import { HomePage } from "./features/home/home-page";
import { ImportPage } from "./features/imports/import-page";
import { InsightsPage } from "./features/insights/insights-page";
import { LoansPage } from "./features/loans/loans-page";
import { ProfilePage } from "./features/profile/profile-page";
import { RecurringPage } from "./features/recurring/recurring-page";
import { SettingsPage } from "./features/settings/settings-page";
import { MorePage } from "./features/shell/more-page";
import { NotFoundPage } from "./features/shell/not-found-page";
import { Shell } from "./features/shell/shell";
import { TagsPage } from "./features/tags/tags-page";
import { transactionSearchSchema } from "./features/transactions/filters";
import { TransactionsPage } from "./features/transactions/transactions-page";
import { UsersPage } from "./features/users/users-page";
import { getSession } from "./lib/api";
import {
  AmountEntryContext,
  DateRangeContext,
  PrivacyContext,
  PrivacyControlContext,
  ThemeContext,
  TotalCardContext,
  usePreferences,
} from "./lib/preferences";
import { createQueryClient, prefetchStartup } from "./lib/query-client";
import { queryKeys } from "./lib/query-keys";

const client = createQueryClient();
// The ledgers are needed as soon as the session is known: ask for them beside it.
void prefetchStartup(client);
/** Forgets the signed-in person, then goes to the sign-in page. */
async function signedOut() {
  await forgetSession(client);
  await router.navigate({ to: "/" });
}
function Root() {
  const preferences = usePreferences();
  const session = useQuery({
    queryKey: queryKeys.session,
    queryFn: getSession,
  });
  if (session.isPending)
    return (
      <main className="loading" role="status">
        Opening your ledger…
      </main>
    );
  if (session.isError)
    return (
      <main className="loading">
        <h1>Couldn't reach your ledger.</h1>
        <p>Please try again in a moment.</p>
        <button
          type="button"
          className="ui-btn ui-btn-primary"
          onClick={() => void session.refetch()}
        >
          Try again
        </button>
      </main>
    );
  if (!session.data)
    return (
      <SignIn
        onSuccess={async () => {
          // Whoever signs in now is not necessarily who was here before.
          forgetPerson(client);
          await client.invalidateQueries({ queryKey: queryKeys.session });
        }}
      />
    );
  return (
    <PasswordGate key={session.data.user.id} onSignOut={signedOut}>
      <PrivacyContext value={preferences.privateMode}>
        <PrivacyControlContext
          value={{
            privateMode: preferences.privateMode,
            setPrivateMode: preferences.setPrivateMode,
          }}
        >
          <AmountEntryContext
            value={{
              centsFirst: preferences.centsFirst,
              setCentsFirst: preferences.setCentsFirst,
            }}
          >
            <TotalCardContext
              value={{
                show: preferences.showTotal,
                setShow: preferences.setShowTotal,
                open: preferences.totalOpen,
                setOpen: preferences.setTotalOpen,
              }}
            >
              <DateRangeContext
                value={{
                  rolling: preferences.rollingRanges,
                  setRolling: preferences.setRollingRanges,
                }}
              >
                <ThemeContext
                  value={{
                    theme: preferences.theme,
                    setTheme: preferences.setTheme,
                  }}
                >
                  <Shell
                    key={session.data.user.id}
                    preferences={preferences}
                    session={session.data}
                    onSignOut={signedOut}
                  />
                </ThemeContext>
              </DateRangeContext>
            </TotalCardContext>
          </AmountEntryContext>
        </PrivacyControlContext>
      </PrivacyContext>
    </PasswordGate>
  );
}
const rootRoute = createRootRoute({
  component: Root,
  notFoundComponent: NotFoundPage,
});
const home = createRoute({
  getParentRoute: () => rootRoute,
  path: "/",
  component: HomePage,
});
const transactions = createRoute({
  getParentRoute: () => rootRoute,
  path: "/transactions",
  validateSearch: (search) => transactionSearchSchema.parse(search),
  component: TransactionsPage,
});
const budgets = createRoute({
  getParentRoute: () => rootRoute,
  path: "/budgets",
  component: BudgetsPage,
});
const insights = createRoute({
  getParentRoute: () => rootRoute,
  path: "/insights",
  component: InsightsPage,
});
const more = createRoute({
  getParentRoute: () => rootRoute,
  path: "/more",
  component: MorePage,
});
const accounts = createRoute({
  getParentRoute: () => rootRoute,
  path: "/accounts",
  component: AccountsPage,
});
const categories = createRoute({
  getParentRoute: () => rootRoute,
  path: "/categories",
  component: CategoriesPage,
});
const currenciesRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: "/currencies",
  component: CurrenciesPage,
});
const recurring = createRoute({
  getParentRoute: () => rootRoute,
  path: "/recurring",
  component: RecurringPage,
});
const clients = createRoute({
  getParentRoute: () => rootRoute,
  path: "/clients",
  component: ClientsPage,
});
// One client has its own address; the list page above stays mounted and reads it (ADR 0047).
const clientDetail = createRoute({
  getParentRoute: () => clients,
  path: "$clientId",
});
const settings = createRoute({
  getParentRoute: () => rootRoute,
  path: "/settings",
  component: SettingsPage,
});
const profile = createRoute({
  getParentRoute: () => rootRoute,
  path: "/profile",
  component: ProfilePage,
});
const usersRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: "/users",
  component: UsersPage,
});
const importRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: "/import",
  component: ImportPage,
});
const tagsRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: "/tags",
  component: TagsPage,
});
const loans = createRoute({
  getParentRoute: () => rootRoute,
  path: "/loans",
  component: LoansPage,
});
// One person has its own address; the list page above stays mounted and reads it (ADR 0047).
const loanPerson = createRoute({
  getParentRoute: () => loans,
  path: "$personId",
});
const router = createRouter({
  routeTree: rootRoute.addChildren([
    home,
    transactions,
    budgets,
    insights,
    more,
    accounts,
    categories,
    tagsRoute,
    currenciesRoute,
    recurring,
    clients.addChildren([clientDetail]),
    loans.addChildren([loanPerson]),
    importRoute,
    settings,
    profile,
    usersRoute,
  ]),
});
declare module "@tanstack/react-router" {
  interface Register {
    router: typeof router;
  }
}
const root = document.getElementById("root");
if (!root) throw new Error("Missing root element");
createRoot(root).render(
  <StrictMode>
    <QueryClientProvider client={client}>
      <RouterProvider router={router} />
    </QueryClientProvider>
  </StrictMode>,
);
// The installable app's service worker (ADR 0041): production builds only, so development and tests are unaffected.
if (import.meta.env.PROD && "serviceWorker" in navigator)
  window.addEventListener("load", () => {
    navigator.serviceWorker.register("/sw.js").catch(() => undefined);
  });
