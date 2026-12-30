import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { App } from "../App";
import { ApiError, apiClient } from "../api/client";

describe("Public Legal Pages (/legal/terms & /legal/privacy)", () => {
  beforeEach(() => {
    window.history.replaceState(null, "", "/");
    vi.spyOn(apiClient, "getMe").mockRejectedValue(new ApiError(401, "UNAUTHORIZED", "Unauthorized"));
    vi.spyOn(apiClient, "listPublicTenants").mockResolvedValue([]);
    vi.spyOn(apiClient, "getPublicTrustStatus").mockResolvedValue({
      overallStatus: "OPERATIONAL",
      checkedAt: "2026-12-30T08:00:00Z",
      uptimeTarget: "99.9%",
      platformVersion: "QTS SSO",
      activeTenants: 1,
      activeApps: 1,
      services: [],
      controls: []
    });
  });

  afterEach(() => {
    vi.restoreAllMocks();
    window.history.replaceState(null, "", "/");
  });

  it("opens Terms of Service from login footer and switches to ND 13 Privacy Policy", async () => {
    render(<App />);

    await waitFor(() => {
      expect(screen.getByTestId("login-view")).toBeInTheDocument();
    });

    fireEvent.click(screen.getByTestId("login-legal-terms-link"));

    expect(screen.getByTestId("public-legal-page")).toHaveAttribute("data-legal-doc", "terms");
    expect(window.location.pathname).toBe("/legal/terms");
    expect(screen.getByText(/Điều khoản sử dụng dịch vụ QTS SSO & QSystem/i)).toBeInTheDocument();

    fireEvent.click(screen.getByTestId("legal-tab-privacy"));

    expect(screen.getByTestId("public-legal-page")).toHaveAttribute("data-legal-doc", "privacy");
    expect(window.location.pathname).toBe("/legal/privacy");
    expect(screen.getByText(/Nghị định số 13\/2023\/NĐ-CP/i)).toBeInTheDocument();
    expect(screen.getByText(/Cục An ninh mạng.*A05/i)).toBeInTheDocument();
  });

  it("loads /legal/privacy directly without authentication and supports EN toggle", async () => {
    window.history.replaceState(null, "", "/legal/privacy");
    render(<App />);

    expect(screen.getByTestId("public-legal-page")).toHaveAttribute("data-legal-doc", "privacy");
    expect(screen.getAllByText(/72 giờ/i).length).toBeGreaterThanOrEqual(2);

    fireEvent.click(screen.getByTestId("legal-locale-btn"));
    expect(screen.getByText(/Vietnam Government Decree No\. 13\/2023\/ND-CP/i)).toBeInTheDocument();

    fireEvent.click(screen.getByTestId("legal-back-portal-btn"));
    expect(window.location.pathname).toBe("/");
  });

  it("links to both legal documents from Trust Status page", async () => {
    window.history.replaceState(null, "", "/trust");
    render(<App />);

    expect(screen.getByTestId("public-trust-page")).toBeInTheDocument();
    fireEvent.click(screen.getByTestId("trust-legal-privacy-link"));

    expect(screen.getByTestId("public-legal-page")).toHaveAttribute("data-legal-doc", "privacy");
    expect(window.location.pathname).toBe("/legal/privacy");
  });
});
