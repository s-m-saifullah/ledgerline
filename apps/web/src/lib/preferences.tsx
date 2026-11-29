import { createContext, useEffect, useState } from "react";

export const PrivacyContext = createContext(false);
/** Privacy mode with its setter, for the Settings page (the header eye button changes it too). */
export const PrivacyControlContext = createContext<{
  privateMode: boolean;
  setPrivateMode: (on: boolean) => void;
}>({ privateMode: false, setPrivateMode: () => {} });
/** Whether amounts are typed from the cents (digits fill in from the right), and how to change it. */
export const AmountEntryContext = createContext<{
  centsFirst: boolean;
  setCentsFirst: (on: boolean) => void;
}>({ centsFirst: false, setCentsFirst: () => {} });

/** The total card on Transactions: whether it is shown at all (a Settings choice) and whether it is open. */
export const TotalCardContext = createContext<{
  show: boolean;
  setShow: (on: boolean) => void;
  open: boolean;
  setOpen: (open: boolean) => void;
}>({ show: true, setShow: () => {}, open: false, setOpen: () => {} });

/**
 * How the Transactions Date range counts "Last 3 months", "Last 6 months" and "Last year": true (the default) is a window
 * that ends today, false is whole calendar months before this one. A Settings choice, kept on this device.
 */
export const DateRangeContext = createContext<{
  rolling: boolean;
  setRolling: (on: boolean) => void;
}>({ rolling: true, setRolling: () => {} });

/** Signs the owner out of this device, for the Settings page (the sidebar's owner row and the palette do the same). */
export const SignOutContext = createContext<() => void>(() => {});

type Theme = "light" | "dark" | "system";
/** The saved theme choice, including "system", for the Appearance setting. */
export const ThemeContext = createContext<{
  theme: Theme;
  setTheme: (theme: Theme) => void;
}>({ theme: "system", setTheme: () => {} });
export type Preferences = ReturnType<typeof usePreferences>;
export function usePreferences() {
  const [theme, setTheme] = useState<Theme>(() => {
    const stored = localStorage.getItem("ledgerline.theme");
    return stored === "light" || stored === "dark" ? stored : "system";
  });
  const [privateMode, setPrivateMode] = useState(
    () => localStorage.getItem("ledgerline.privacy") === "true",
  );
  const [centsFirst, setCentsFirst] = useState(
    () => localStorage.getItem("ledgerline.centsFirst") === "true",
  );
  // Shown unless it was turned off; shut unless it was left open.
  const [showTotal, setShowTotal] = useState(
    () => localStorage.getItem("ledgerline.showTotal") !== "false",
  );
  const [totalOpen, setTotalOpen] = useState(
    () => localStorage.getItem("ledgerline.totalOpen") === "true",
  );
  // Counting back from today unless it was turned off.
  const [rollingRanges, setRollingRanges] = useState(
    () => localStorage.getItem("ledgerline.rollingRanges") !== "false",
  );
  const [systemDark, setSystemDark] = useState(
    () => matchMedia("(prefers-color-scheme: dark)").matches,
  );
  const resolvedTheme =
    theme === "system" ? (systemDark ? "dark" : "light") : theme;
  useEffect(() => {
    const media = matchMedia("(prefers-color-scheme: dark)");
    const update = () => setSystemDark(media.matches);
    update();
    media.addEventListener("change", update);
    return () => media.removeEventListener("change", update);
  }, []);
  useEffect(() => {
    document.documentElement.dataset.theme = resolvedTheme;
    localStorage.setItem("ledgerline.theme", theme);
  }, [theme, resolvedTheme]);
  useEffect(() => {
    document.documentElement.dataset.privacy = String(privateMode);
    localStorage.setItem("ledgerline.privacy", String(privateMode));
  }, [privateMode]);
  useEffect(() => {
    localStorage.setItem("ledgerline.centsFirst", String(centsFirst));
  }, [centsFirst]);
  useEffect(() => {
    localStorage.setItem("ledgerline.showTotal", String(showTotal));
  }, [showTotal]);
  useEffect(() => {
    localStorage.setItem("ledgerline.totalOpen", String(totalOpen));
  }, [totalOpen]);
  useEffect(() => {
    localStorage.setItem("ledgerline.rollingRanges", String(rollingRanges));
  }, [rollingRanges]);
  return {
    rollingRanges,
    setRollingRanges,
    showTotal,
    setShowTotal,
    totalOpen,
    setTotalOpen,
    theme,
    resolvedTheme,
    setTheme,
    privateMode,
    setPrivateMode,
    centsFirst,
    setCentsFirst,
  };
}
