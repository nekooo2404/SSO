import { describe, expect, it } from "vitest";
import {
  deriveUsernameFromEmail,
  formatCredentialsHandoffMessage,
  splitVietnameseFullName,
  suggestUnitSlug
} from "../onboarding";

describe("Company & Owner Onboarding Helpers", () => {
  it("suggestUnitSlug strips Vietnamese diacritics and legal entity prefixes cleanly", () => {
    expect(suggestUnitSlug("Công ty TNHH Minh Anh")).toBe("minh-anh");
    expect(suggestUnitSlug("Công ty Cổ phần QTS")).toBe("qts");
    expect(suggestUnitSlug("Tập đoàn Hòa Phát")).toBe("hoa-phat");
    expect(suggestUnitSlug("Công ty TNHH TM DV Đại Phát 247")).toBe("dai-phat-247");
    expect(suggestUnitSlug("Platform")).toBe("");
    expect(suggestUnitSlug("Master")).toBe("");
    expect(suggestUnitSlug("")).toBe("");
  });

  it("splitVietnameseFullName splits natural Vietnamese names into lastName and firstName", () => {
    expect(splitVietnameseFullName("Nguyễn Văn An")).toEqual({
      lastName: "Nguyễn Văn",
      firstName: "An"
    });
    expect(splitVietnameseFullName("Bùi Đức Hòa")).toEqual({
      lastName: "Bùi Đức",
      firstName: "Hòa"
    });
    expect(splitVietnameseFullName("Linh")).toEqual({
      lastName: "Linh",
      firstName: "Linh"
    });
  });

  it("deriveUsernameFromEmail extracts safe local part", () => {
    expect(deriveUsernameFromEmail("an.nv@minhanh.vn")).toBe("an.nv");
    expect(deriveUsernameFromEmail("CEO@QTSGroup.vn")).toBe("ceo");
  });

  it("formatCredentialsHandoffMessage produces ready-to-send onboarding text", () => {
    const msg = formatCredentialsHandoffMessage(
      {
        fullName: "Nguyễn Văn An",
        email: "an.nv@minhanh.vn",
        unitSlug: "minh-anh",
        unitName: "Minh Anh",
        tempPassword: "Qts#8mKp2vR9xL"
      },
      "vi",
      "https://sso.qtsgroup.vn"
    );
    expect(msg).toContain("https://sso.qtsgroup.vn");
    expect(msg).toContain("minh-anh");
    expect(msg).toContain("an.nv@minhanh.vn");
    expect(msg).toContain("Qts#8mKp2vR9xL");
  });
});
