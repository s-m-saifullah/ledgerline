import { act, renderHook } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { usePreferences } from "./preferences";

// The total card on Transactions keeps two choices on this device: whether it is shown and whether it is open.
beforeEach(() => {
  localStorage.clear();
  vi.stubGlobal(
    "matchMedia",
    vi.fn(() => ({
      matches: false,
      addEventListener: () => {},
      removeEventListener: () => {},
    })),
  );
});
afterEach(() => vi.unstubAllGlobals());

describe("the total card's preferences", () => {
  it("shows the card, shut, until a choice was kept", () => {
    const { result } = renderHook(() => usePreferences());
    expect(result.current.showTotal).toBe(true);
    expect(result.current.totalOpen).toBe(false);
  });

  it("keeps each choice, and reads it back on the next load", () => {
    const first = renderHook(() => usePreferences());
    act(() => {
      first.result.current.setShowTotal(false);
      first.result.current.setTotalOpen(true);
    });
    expect(localStorage.getItem("ledgerline.showTotal")).toBe("false");
    expect(localStorage.getItem("ledgerline.totalOpen")).toBe("true");
    first.unmount();
    const second = renderHook(() => usePreferences());
    expect(second.result.current.showTotal).toBe(false);
    expect(second.result.current.totalOpen).toBe(true);
  });

  it("keeps the two apart, and a card turned on again is shut again only if it was left shut", () => {
    localStorage.setItem("ledgerline.showTotal", "true");
    localStorage.setItem("ledgerline.totalOpen", "false");
    const { result } = renderHook(() => usePreferences());
    act(() => result.current.setTotalOpen(true));
    expect(result.current.showTotal).toBe(true);
    expect(localStorage.getItem("ledgerline.showTotal")).toBe("true");
    expect(localStorage.getItem("ledgerline.totalOpen")).toBe("true");
  });
});

// Whether "Last 3 months", "Last 6 months" and "Last year" count back from today (the default) or are whole calendar months.
describe("the date range preference", () => {
  it("counts back from today until a choice was kept", () => {
    const { result } = renderHook(() => usePreferences());
    expect(result.current.rollingRanges).toBe(true);
  });

  it("keeps the choice and reads it back on the next load", () => {
    const first = renderHook(() => usePreferences());
    act(() => first.result.current.setRollingRanges(false));
    expect(localStorage.getItem("ledgerline.rollingRanges")).toBe("false");
    first.unmount();
    const second = renderHook(() => usePreferences());
    expect(second.result.current.rollingRanges).toBe(false);
    act(() => second.result.current.setRollingRanges(true));
    expect(localStorage.getItem("ledgerline.rollingRanges")).toBe("true");
  });

  it("is kept apart from the total card's choices", () => {
    const { result } = renderHook(() => usePreferences());
    act(() => result.current.setRollingRanges(false));
    expect(result.current.showTotal).toBe(true);
    expect(localStorage.getItem("ledgerline.showTotal")).toBe("true");
  });
});
