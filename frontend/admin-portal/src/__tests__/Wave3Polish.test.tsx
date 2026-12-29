import { render, screen, fireEvent, waitFor } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { apiClient, ApiError } from "../api/client";
import { App, REMEMBERED_COMPANY_ID_KEY } from "../App";
import { QuickHelpDialog } from "../components/ui/QuickHelpDialog";

vi.mock("../api/client", async (importOriginal) => {
  const actual = await importOriginal<typeof import("../api/client")>();
  return {
    ...actual,
    apiClient: {
      ...actual.apiClient,
      getMe: vi.fn(),
      listPublicTenants: vi.fn(),
      discoverByEmail: vi.fn(),
      onStepUpRequired: vi.fn(() => () => {})
    }
  };
});

const mockedClient = vi.mocked(apiClient);

describe("Wave 3 Polish — A01 Sign-in Discovery & A09 Task-Based Help", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    window.localStorage.clear();
    window.history.replaceState(null, "", "/");
  });

  it("A01 distinguishes 'Xóa nội dung' vs 'Quên đơn vị này', verifies unit before naming CTA, and offers dedicated Platform Admin link", async () => {
    window.localStorage.setItem(REMEMBERED_COMPANY_ID_KEY, "qts");
    mockedClient.getMe.mockRejectedValue(new ApiError(401, "UNAUTHORIZED", "Unauthorized"));
    mockedClient.listPublicTenants.mockResolvedValue([
      { id: "t-qts", unitCode: "qts", displayName: "QTS Group" }
    ]);

    render(<App />);

    await waitFor(() => {
      expect(screen.getByTestId("login-view")).toBeInTheDocument();
    });

    // Verified unit -> CTA says "Tiếp tục đến QTS Group"
    await waitFor(() => {
      expect(screen.getByTestId("login-platform-btn")).toHaveTextContent("Tiếp tục đến QTS Group");
    });

    // Dedicated Platform Admin link exists (no longer telling admins to leave input blank)
    expect(screen.getByTestId("platform-admin-login-link")).toHaveAttribute(
      "href",
      "/oauth2/authorization/platform"
    );

    // "Xóa nội dung" clears input WITHOUT wiping remembered localStorage
    fireEvent.click(screen.getByTestId("clear-company-id-btn"));
    expect((screen.getByTestId("login-company-id-input") as HTMLInputElement).value).toBe("");
    expect(window.localStorage.getItem(REMEMBERED_COMPANY_ID_KEY)).toBe("qts");
    expect(screen.getByTestId("login-platform-btn")).toHaveTextContent(/^Tiếp tục$/);

    // "Quên đơn vị này" removes remembered localStorage key
    fireEvent.click(screen.getByTestId("forget-company-id-btn"));
    expect(window.localStorage.getItem(REMEMBERED_COMPANY_ID_KEY)).toBeNull();
  });

  it("A09 QuickHelpDialog presents task-based guidance without meta copy", () => {
    render(
      <QuickHelpDialog
        open
        section="approvals"
        sectionLabel="Phê duyệt"
        locale="vi"
        onClose={() => {}}
        onOpenTrust={() => {}}
      />
    );
    expect(screen.getByText(/Duyệt hoặc từ chối yêu cầu/i)).toBeInTheDocument();
    expect(screen.getByText(/Hủy yêu cầu bạn lỡ gửi nhầm/i)).toBeInTheDocument();
    expect(screen.queryByText(/Giải thích ngắn gọn bằng ngôn ngữ dễ hiểu/i)).not.toBeInTheDocument();
  });
});
