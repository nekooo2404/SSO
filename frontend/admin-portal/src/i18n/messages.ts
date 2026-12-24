export type Locale = "vi" | "en";

export interface Messages {
  app: {
    brandTitle: string;
    brandSubtitle: string;
    globalScope: string;
    tenantScope: string;
    switchLang: string;
    loadingSession: string;
    sessionError: string;
    stepUpTitle: string;
    stepUpDescription: (maxAge: number) => string;
    stepUpReauthButton: string;
    dismiss: string;
    logout: string;
    loginTitle: string;
    loginSubtitle: string;
    loginPlatformButton: string;
    loginDivider: string;
    loginTenantLabel: string;
    loginTenantPlaceholder: string;
    loginTenantButton: string;
    loginTenantInvalid: string;
    loginAuthError: string;
    loginSecurityNote: string;
    loginPostureTitle: string;
    loginPostureOidc: string;
    loginPostureSod: string;
    loginPostureMfa: string;
    navCoreGroup: string;
    navDirectoryGroup: string;
    navGovernanceGroup: string;
    toggleNavigation: string;
  };
  nav: {
    dashboard: string;
    tenants: string;
    apps: string;
    users: string;
    approvals: string;
    auditDlq: string;
    hrmSimulator: string;
  };
  common: {
    refresh: string;
    loading: string;
    save: string;
    cancel: string;
    close: string;
    submit: string;
    confirm: string;
    copy: string;
    copied: string;
    status: string;
    actions: string;
    version: string;
    tenant: string;
    allTenants: string;
    filterByTenant: string;
    noData: string;
    legalHold: string;
    yes: string;
    no: string;
  };
  dashboard: {
    title: string;
    subtitle: string;
    attentionHeading: string;
    attentionClear: string;
    openApprovalsAction: string;
    openAuditAction: string;
    tenantsCard: string;
    activeLabel: string;
    appsCard: string;
    pendingApprovalsCard: string;
    outboxCard: string;
    pendingShort: string;
    failedShort: string;
    deliveriesCard: string;
    dlqShort: string;
  };
  tenants: {
    title: string;
    subtitle: string;
    createButton: string;
    createTitle: string;
    slug: string;
    displayName: string;
    isolationMode: string;
    initialAdminUsername: string;
    initialAdminEmail: string;
    editButton: string;
    slugInvalid: string;
    slugRenameOnlyActiveHint: string;
    slugRenameWarning: (oldSlug: string, newSlug: string) => string;
    confirmRenameSlugTitle: string;
    confirmRenameSlugBody: (oldSlug: string, newSlug: string) => string;
    confirmRenameSlugButton: string;
    decommissionButton: string;
    finalizeDecommissionButton: string;
    confirmDecommissionTitle: string;
    confirmDecommissionBody: (slug: string) => string;
    confirmFinalizeTitle: string;
    confirmFinalizeBody: (slug: string) => string;
    approvalCreated: string;
    updatedSuccess: string;
    decommissionRequested: string;
    finalizedSuccess: string;
  };
  apps: {
    title: string;
    subtitle: string;
    registerButton: string;
    registerTitle: string;
    appCode: string;
    environment: string;
    clientId: string;
    displayName: string;
    ownerEmail: string;
    fqdn: string;
    redirectUris: string;
    logoutUri: string;
    backchannelLogoutUri: string;
    serviceCidrs: string;
    egressCidrs: string;
    port: string;
    healthPath: string;
    probeExemptNa: string;
    sharedVipApproved: string;
    finalizeRegistration: string;
    promotePilot: string;
    activate: string;
    secretHandoff: string;
    secretAlreadyHandedOff: string;
    secretModalTitle: string;
    secretModalWarning: string;
    clientSecretLabel: string;
    issuerLabel: string;
    ipChangeButton: string;
    ipChangeTitle: string;
    activeIpLabel: string;
    stagedIpLabel: string;
    cutoverButton: string;
    rollbackButton: string;
    offboardButton: string;
    finalizeOffboardButton: string;
    probeLabel: string;
    confirmCutoverTitle: string;
    confirmCutoverBody: (appName: string) => string;
    confirmRollbackTitle: string;
    confirmRollbackBody: (appName: string) => string;
    confirmOffboardTitle: string;
    confirmOffboardBody: (appName: string) => string;
    confirmFinalizeOffboardTitle: string;
    confirmFinalizeOffboardBody: (appName: string) => string;
  };
  users: {
    title: string;
    subtitle: string;
    hrmNotice: string;
    createLocalButton: string;
    createLocalTitle: string;
    employeeCode: string;
    email: string;
    firstName: string;
    lastName: string;
    fullName: string;
    source: string;
    hrmReadOnlyBadge: string;
    localEditableBadge: string;
    editProfile: string;
    editProfileTitle: string;
    toggleLegalHold: string;
    revokeSessions: string;
    resetMfa: string;
    requestDelete: string;
    finalizeDelete: string;
    sessionsRevoked: string;
    mfaReset: string;
    deleteRequested: string;
    confirmRevokeTitle: string;
    confirmRevokeBody: (code: string) => string;
    confirmResetMfaTitle: string;
    confirmResetMfaBody: (code: string) => string;
    confirmDeleteTitle: string;
    confirmDeleteBody: (code: string) => string;
    confirmFinalizeDeleteTitle: string;
    confirmFinalizeDeleteBody: (code: string) => string;
  };
  approvals: {
    title: string;
    subtitle: string;
    pendingTab: string;
    decidedTab: string;
    actionType: string;
    requester: string;
    approver: string;
    operationId: string;
    payloadPreview: string;
    reasonLabel: string;
    reasonPlaceholder: string;
    approveButton: string;
    rejectButton: string;
    sodDisabledHint: string;
    approvedSuccess: string;
    rejectedSuccess: string;
  };
  auditDlq: {
    title: string;
    subtitle: string;
    auditTab: string;
    outboxTab: string;
    operationIdLabel: string;
    correlationIdLabel: string;
    operationIdPlaceholder: string;
    correlationIdPlaceholder: string;
    searchButton: string;
    actor: string;
    action: string;
    target: string;
    outcome: string;
    timestamp: string;
    eventId: string;
    eventType: string;
    attempts: string;
    deliveries: string;
    retryButton: string;
    retriedSuccess: string;
    statusFilter: string;
    allStatuses: string;
  };
  hrmSimulator: {
    title: string;
    subtitle: string;
    devWarning: string;
    tenantSlug: string;
    employeeCode: string;
    eventType: string;
    sourceVersion: string;
    email: string;
    firstName: string;
    lastName: string;
    idempotencyKey: string;
    sendEvent: string;
    resultTitle: string;
  };
}

export const messages: Record<Locale, Messages> = {
  vi: {
    app: {
      brandTitle: "Enterprise SSO",
      brandSubtitle: "Cổng Quản Trị Định Danh",
      globalScope: "Toàn hệ thống",
      tenantScope: "Tenant",
      switchLang: "EN",
      loadingSession: "Đang tải phiên quản trị...",
      sessionError: "Không thể xác thực phiên quản trị. Kiểm tra kết nối BFF.",
      stepUpTitle: "Yêu cầu xác thực lại MFA (Step-Up)",
      stepUpDescription: (maxAge) =>
        `Thao tác nhạy cảm yêu cầu phiên MFA được xác thực trong vòng ${maxAge} giây (${Math.round(
          maxAge / 60
        )} phút). Vui lòng xác thực lại để tiếp tục.`,
      stepUpReauthButton: "Xác thực lại MFA",
      dismiss: "Đóng",
      logout: "Đăng xuất",
      loginTitle: "Đăng nhập Cổng Quản Trị SSO",
      loginSubtitle: "Chọn phạm vi quản trị để tiếp tục.",
      loginPlatformButton: "Đăng nhập Global Admin (Platform)",
      loginDivider: "hoặc đăng nhập quản trị đơn vị",
      loginTenantLabel: "Mã đơn vị (Tenant Slug)",
      loginTenantPlaceholder: "Ví dụ: cty-b",
      loginTenantButton: "Đăng nhập Tenant Admin",
      loginTenantInvalid: "Mã đơn vị chỉ gồm chữ thường, số và dấu gạch ngang (2-49 ký tự).",
      loginAuthError: "Đăng nhập OIDC không thành công. Vui lòng thử lại hoặc liên hệ quản trị viên.",
      loginSecurityNote:
        "Không lưu token trong trình duyệt. Phiên làm việc sử dụng HttpOnly cookie và bảo vệ CSRF.",
      loginPostureTitle: "Kiểm soát bảo mật phiên",
      loginPostureOidc: "OIDC + PKCE (S256) · Phiên BFF quản lý phía máy chủ",
      loginPostureSod: "Phê duyệt 4 mắt (Maker-Checker) tách biệt nhiệm vụ",
      loginPostureMfa: "Bắt buộc Step-Up MFA & Nhật ký kiểm toán bất biến",
      navCoreGroup: "Vận hành",
      navDirectoryGroup: "Danh mục",
      navGovernanceGroup: "Kiểm soát",
      toggleNavigation: "Bật/tắt menu điều hướng"
    },
    nav: {
      dashboard: "Tổng quan",
      tenants: "Đơn vị (Tenants)",
      apps: "Ứng dụng & IP/CIDR",
      users: "Người dùng",
      approvals: "Phê duyệt (4 mắt)",
      auditDlq: "Nhật ký & Outbox/DLQ",
      hrmSimulator: "Mô phỏng HRM (Dev)"
    },
    common: {
      refresh: "Làm mới",
      loading: "Đang tải...",
      save: "Lưu thay đổi",
      cancel: "Hủy",
      close: "Đóng",
      submit: "Gửi yêu cầu",
      confirm: "Xác nhận",
      copy: "Sao chép",
      copied: "Đã sao chép",
      status: "Trạng thái",
      actions: "Thao tác",
      version: "Phiên bản",
      tenant: "Đơn vị",
      allTenants: "Tất cả đơn vị",
      filterByTenant: "Lọc theo đơn vị",
      noData: "Chưa có dữ liệu.",
      legalHold: "Giữ pháp lý",
      yes: "Có",
      no: "Không"
    },
    dashboard: {
      title: "Tổng quan hệ thống",
      subtitle: "Giám sát nhanh trạng thái đơn vị, ứng dụng, phê duyệt và hàng đợi sự kiện.",
      attentionHeading: "Cần xử lý ngay",
      attentionClear: "Không có yêu cầu chờ duyệt hay sự kiện lỗi trong hàng đợi.",
      openApprovalsAction: "Mở hàng đợi phê duyệt",
      openAuditAction: "Xem Outbox & DLQ",
      tenantsCard: "Đơn vị (Tenants)",
      activeLabel: "Đang hoạt động",
      appsCard: "Ứng dụng tích hợp",
      pendingApprovalsCard: "Chờ phê duyệt 4 mắt",
      outboxCard: "Sự kiện Outbox",
      pendingShort: "Đang chờ",
      failedShort: "Thất bại",
      deliveriesCard: "Chuyển phát ứng dụng",
      dlqShort: "DLQ / Lỗi"
    },
    tenants: {
      title: "Quản lý Đơn vị (Tenants)",
      subtitle: "Tạo đơn vị qua quy trình phê duyệt 4 mắt, cập nhật thông tin và giải thể an toàn.",
      createButton: "Tạo đơn vị mới",
      createTitle: "Yêu cầu tạo đơn vị (TENANT_CREATE)",
      slug: "Mã định danh (slug)",
      displayName: "Tên hiển thị",
      isolationMode: "Chế độ cách ly",
      initialAdminUsername: "Tài khoản quản trị ban đầu",
      initialAdminEmail: "Email quản trị ban đầu",
      editButton: "Chỉnh sửa",
      slugInvalid:
        "Mã định danh chỉ gồm chữ thường, số và dấu gạch ngang (2-49 ký tự), không dùng 'platform' hoặc 'master'.",
      slugRenameOnlyActiveHint: "Chỉ được đổi mã định danh khi đơn vị ở trạng thái ACTIVE.",
      slugRenameWarning: (oldSlug, newSlug) =>
        `Đổi mã định danh từ "${oldSlug}" sang "${newSlug}" sẽ đổi tên Keycloak Realm và OIDC Issuer (/realms/${newSlug}). Các ứng dụng đang tích hợp cần cập nhật lại OIDC Issuer tương ứng.`,
      confirmRenameSlugTitle: "Xác nhận đổi mã định danh đơn vị",
      confirmRenameSlugBody: (oldSlug, newSlug) =>
        `Bạn có chắc muốn đổi mã định danh từ "${oldSlug}" sang "${newSlug}"? Thao tác này sẽ đổi tên Keycloak Realm, cập nhật OIDC Issuer (/realms/${newSlug}) và yêu cầu phiên MFA mới (Step-Up). Các ứng dụng đang kết nối tới "${oldSlug}" cần cập nhật cấu hình Issuer.`,
      confirmRenameSlugButton: "Xác nhận đổi mã",
      decommissionButton: "Yêu cầu giải thể",
      finalizeDecommissionButton: "Hoàn tất giải thể",
      confirmDecommissionTitle: "Xác nhận yêu cầu giải thể đơn vị",
      confirmDecommissionBody: (slug) =>
        `Gửi yêu cầu phê duyệt 4 mắt để giải thể đơn vị "${slug}"? Sau khi được duyệt, đăng nhập trên realm này sẽ bị khóa.`,
      confirmFinalizeTitle: "Xác nhận hoàn tất giải thể đơn vị",
      confirmFinalizeBody: (slug) =>
        `Hoàn tất giải thể và xóa vĩnh viễn realm cùng secret Vault của đơn vị "${slug}"? Thao tác này không thể hoàn tác.`,
      approvalCreated: "Đã tạo yêu cầu phê duyệt đơn vị",
      updatedSuccess: "Đã cập nhật đơn vị thành công",
      decommissionRequested: "Đã gửi yêu cầu giải thể đơn vị",
      finalizedSuccess: "Đã xử lý hoàn tất giải thể"
    },
    apps: {
      title: "Ứng dụng & Cấu hình IP/CIDR",
      subtitle: "Đăng ký OIDC client, bàn giao secret một lần và chuyển đổi IP/CIDR an toàn.",
      registerButton: "Đăng ký ứng dụng",
      registerTitle: "Yêu cầu đăng ký ứng dụng (APP_REGISTER)",
      appCode: "Mã ứng dụng",
      environment: "Môi trường",
      clientId: "Client ID (tuỳ chọn)",
      displayName: "Tên ứng dụng",
      ownerEmail: "Email chủ sở hữu",
      fqdn: "Tên miền (FQDN)",
      redirectUris: "Redirect URIs (mỗi dòng 1 URI)",
      logoutUri: "Logout URI",
      backchannelLogoutUri: "Back-channel Logout URI",
      serviceCidrs: "Service CIDRs (phân tách bằng dấu phẩy)",
      egressCidrs: "Egress CIDRs (tuỳ chọn)",
      port: "Cổng dịch vụ",
      healthPath: "Health Check Path",
      probeExemptNa: "Miễn kiểm tra probe (N/A)",
      sharedVipApproved: "Đã duyệt Shared VIP",
      finalizeRegistration: "Hoàn tất đăng ký",
      promotePilot: "Lên Pilot",
      activate: "Kích hoạt Active",
      secretHandoff: "Nhận Secret (1 lần)",
      secretAlreadyHandedOff: "Đã bàn giao Secret",
      secretModalTitle: "Bàn giao Client Secret một lần",
      secretModalWarning:
        "CẢNH BÁO BẢO MẬT: Secret này chỉ hiển thị DUY NHẤT MỘT LẦN và không thể xem lại sau khi đóng cửa sổ này. Hãy sao chép và lưu vào Vault ứng dụng ngay lập tức.",
      clientSecretLabel: "Client Secret",
      issuerLabel: "OIDC Issuer",
      ipChangeButton: "Đổi IP/CIDR",
      ipChangeTitle: "Yêu cầu thay đổi IP/CIDR (APP_IP_CHANGE)",
      activeIpLabel: "IP/CIDR Đang chạy (ACTIVE)",
      stagedIpLabel: "IP/CIDR Chờ cắt chuyển (STAGED)",
      cutoverButton: "Cắt chuyển (Cutover)",
      rollbackButton: "Hoàn tác (Rollback)",
      offboardButton: "Yêu cầu gỡ bỏ",
      finalizeOffboardButton: "Hoàn tất gỡ bỏ",
      probeLabel: "Probe",
      confirmCutoverTitle: "Xác nhận cắt chuyển IP/CIDR",
      confirmCutoverBody: (appName) =>
        `Chuyển cấu hình STAGED thành ACTIVE cho ứng dụng "${appName}" và ngừng dải IP cũ?`,
      confirmRollbackTitle: "Xác nhận hoàn tác IP/CIDR",
      confirmRollbackBody: (appName) =>
        `Hủy cấu hình IP/CIDR STAGED của ứng dụng "${appName}" và giữ nguyên cấu hình ACTIVE hiện tại?`,
      confirmOffboardTitle: "Xác nhận yêu cầu gỡ bỏ ứng dụng",
      confirmOffboardBody: (appName) =>
        `Gửi yêu cầu phê duyệt 4 mắt để gỡ tích hợp SSO của ứng dụng "${appName}"?`,
      confirmFinalizeOffboardTitle: "Xác nhận hoàn tất gỡ bỏ ứng dụng",
      confirmFinalizeOffboardBody: (appName) =>
        `Xóa OIDC client và secret của ứng dụng "${appName}" khỏi hệ thống SSO? Dữ liệu nghiệp vụ cục bộ của ứng dụng không bị ảnh hưởng.`
    },
    users: {
      title: "Quản lý Người dùng",
      subtitle:
        "HRM là nguồn định danh gốc (chỉ đọc hồ sơ); chỉ tài khoản ngoại lệ LOCAL được chỉnh sửa trực tiếp.",
      hrmNotice:
        "Tài khoản nguồn HRM đồng bộ tự động (chỉ đọc email/họ tên). Quản trị viên vẫn có thể thu hồi phiên, đặt lại MFA, bật giữ pháp lý hoặc yêu cầu xóa.",
      createLocalButton: "Tạo tài khoản LOCAL",
      createLocalTitle: "Tạo tài khoản ngoại lệ LOCAL",
      employeeCode: "Mã nhân sự",
      email: "Email",
      firstName: "Tên",
      lastName: "Họ",
      fullName: "Họ và tên",
      source: "Nguồn định danh",
      hrmReadOnlyBadge: "HRM · Chỉ đọc",
      localEditableBadge: "LOCAL · Có thể sửa",
      editProfile: "Sửa hồ sơ",
      editProfileTitle: "Chỉnh sửa hồ sơ tài khoản LOCAL",
      toggleLegalHold: "Đổi giữ pháp lý",
      revokeSessions: "Thu hồi phiên",
      resetMfa: "Đặt lại MFA",
      requestDelete: "Yêu cầu xóa",
      finalizeDelete: "Hoàn tất xóa",
      sessionsRevoked: "Đã thu hồi toàn bộ phiên đăng nhập",
      mfaReset: "Đã đặt lại MFA cho người dùng",
      deleteRequested: "Đã tạo yêu cầu phê duyệt xóa người dùng",
      confirmRevokeTitle: "Xác nhận thu hồi toàn bộ phiên",
      confirmRevokeBody: (code) =>
        `Thu hồi ngay lập tức mọi phiên SSO đang hoạt động của tài khoản "${code}" và phát sự kiện SESSION_REVOKED?`,
      confirmResetMfaTitle: "Xác nhận đặt lại MFA",
      confirmResetMfaBody: (code) =>
        `Đặt lại MFA và thu hồi phiên hiện tại của tài khoản "${code}"? Người dùng sẽ cần thiết lập lại ứng dụng xác thực.`,
      confirmDeleteTitle: "Xác nhận yêu cầu xóa tài khoản",
      confirmDeleteBody: (code) =>
        `Gửi yêu cầu phê duyệt 4 mắt để xóa tài khoản "${code}" khỏi SSO?`,
      confirmFinalizeDeleteTitle: "Xác nhận hoàn tất xóa tài khoản",
      confirmFinalizeDeleteBody: (code) =>
        `Xóa vĩnh viễn tài khoản "${code}" trên Keycloak và ẩn danh thông tin cá nhân trong Management DB?`
    },
    approvals: {
      title: "Hàng đợi Phê duyệt (Maker-Checker)",
      subtitle: "Thực thi tách biệt nhiệm vụ (SoD): người tạo yêu cầu không thể tự phê duyệt.",
      pendingTab: "Chờ duyệt",
      decidedTab: "Đã xử lý",
      actionType: "Loại tác vụ",
      requester: "Người yêu cầu",
      approver: "Người phê duyệt",
      operationId: "Mã thao tác",
      payloadPreview: "Nội dung thay đổi (JSON)",
      reasonLabel: "Lý do phê duyệt / từ chối",
      reasonPlaceholder: "Nhập lý do phê duyệt / từ chối...",
      approveButton: "Duyệt",
      rejectButton: "Từ chối",
      sodDisabledHint: "Bị khóa theo nguyên tắc 4 mắt (SoD): Bạn là người tạo yêu cầu này.",
      approvedSuccess: "Đã phê duyệt yêu cầu",
      rejectedSuccess: "Đã từ chối yêu cầu"
    },
    auditDlq: {
      title: "Nhật ký Kiểm toán & Outbox / DLQ",
      subtitle: "Truy vết theo operationId/correlationId và quản lý trạng thái gửi sự kiện tới ứng dụng.",
      auditTab: "Nhật ký kiểm toán",
      outboxTab: "Outbox & DLQ",
      operationIdLabel: "Mã thao tác (Operation ID)",
      correlationIdLabel: "Mã truy vết (Correlation ID)",
      operationIdPlaceholder: "Lọc theo Operation ID...",
      correlationIdPlaceholder: "Lọc theo Correlation ID...",
      searchButton: "Tìm kiếm",
      actor: "Người thực hiện",
      action: "Hành động",
      target: "Đối tượng",
      outcome: "Kết quả",
      timestamp: "Thời gian",
      eventId: "Mã sự kiện",
      eventType: "Loại sự kiện",
      attempts: "Số lần thử",
      deliveries: "Trạng thái ACK theo ứng dụng",
      retryButton: "Thử lại (Retry)",
      retriedSuccess: "Đã đưa sự kiện về hàng đợi PENDING",
      statusFilter: "Trạng thái",
      allStatuses: "Tất cả"
    },
    hrmSimulator: {
      title: "Mô phỏng Sự kiện HRM (Dev Only)",
      subtitle: "Gửi sự kiện vòng đời nhân sự vào Management API để kiểm thử đồng bộ định danh và Outbox.",
      devWarning:
        "Chỉ khả dụng trong profile phát triển (dev). Môi trường production chỉ nhận sự kiện ký HMAC trực tiếp từ HRM.",
      tenantSlug: "Tenant Slug",
      employeeCode: "Mã nhân sự (Employee Code)",
      eventType: "Loại sự kiện HRM",
      sourceVersion: "Source Version",
      email: "Email",
      firstName: "Tên (First Name)",
      lastName: "Họ (Last Name)",
      idempotencyKey: "Idempotency-Key (tuỳ chọn)",
      sendEvent: "Gửi sự kiện mô phỏng",
      resultTitle: "Kết quả đồng bộ HRM"
    }
  },
  en: {
    app: {
      brandTitle: "Enterprise SSO",
      brandSubtitle: "Identity Admin Portal",
      globalScope: "Global Scope",
      tenantScope: "Tenant",
      switchLang: "VI",
      loadingSession: "Loading admin session...",
      sessionError: "Unable to authenticate admin session. Check BFF connectivity.",
      stepUpTitle: "Step-Up MFA Re-Authentication Required",
      stepUpDescription: (maxAge) =>
        `This privileged operation requires MFA authentication within the last ${maxAge} seconds (${Math.round(
          maxAge / 60
        )} minutes). Please re-authenticate to continue.`,
      stepUpReauthButton: "Re-authenticate MFA",
      dismiss: "Dismiss",
      logout: "Logout",
      loginTitle: "Sign in to SSO Admin Portal",
      loginSubtitle: "Choose your administration scope to continue.",
      loginPlatformButton: "Sign in as Global Admin (Platform)",
      loginDivider: "or sign in as tenant admin",
      loginTenantLabel: "Company Code (Tenant Slug)",
      loginTenantPlaceholder: "e.g. cty-b",
      loginTenantButton: "Sign in as Tenant Admin",
      loginTenantInvalid: "Tenant slug must be lowercase letters, digits, or hyphens (2-49 chars).",
      loginAuthError: "OIDC sign-in failed. Please try again or contact your administrator.",
      loginSecurityNote:
        "No tokens are stored in browser storage. Sessions use HttpOnly cookies with CSRF protection.",
      loginPostureTitle: "Session Security Controls",
      loginPostureOidc: "OIDC + PKCE (S256) · Server-side BFF Session",
      loginPostureSod: "Maker-Checker 4-Eyes Separation of Duties",
      loginPostureMfa: "Step-Up MFA Enforcement & Immutable Audit Trail",
      navCoreGroup: "Operations",
      navDirectoryGroup: "Directory",
      navGovernanceGroup: "Governance",
      toggleNavigation: "Toggle navigation menu"
    },
    nav: {
      dashboard: "Overview",
      tenants: "Tenants",
      apps: "Apps & IP/CIDR",
      users: "Users",
      approvals: "Approvals (4-Eyes)",
      auditDlq: "Audit & Outbox/DLQ",
      hrmSimulator: "HRM Simulator (Dev)"
    },
    common: {
      refresh: "Refresh",
      loading: "Loading...",
      save: "Save Changes",
      cancel: "Cancel",
      close: "Close",
      submit: "Submit Request",
      confirm: "Confirm",
      copy: "Copy",
      copied: "Copied",
      status: "Status",
      actions: "Actions",
      version: "Version",
      tenant: "Tenant",
      allTenants: "All Tenants",
      filterByTenant: "Filter by tenant",
      noData: "No records found.",
      legalHold: "Legal Hold",
      yes: "Yes",
      no: "No"
    },
    dashboard: {
      title: "System Overview",
      subtitle: "Live snapshot of tenants, applications, Maker-Checker approvals, and event queues.",
      attentionHeading: "Requires attention",
      attentionClear: "No pending approvals or failed outbox/DLQ events.",
      openApprovalsAction: "Open approval queue",
      openAuditAction: "Inspect Outbox & DLQ",
      tenantsCard: "Tenants",
      activeLabel: "Active",
      appsCard: "Applications",
      pendingApprovalsCard: "Pending Approvals",
      outboxCard: "Outbox Events",
      pendingShort: "Pending",
      failedShort: "Failed",
      deliveriesCard: "App Deliveries",
      dlqShort: "DLQ / Failed"
    },
    tenants: {
      title: "Tenant Management",
      subtitle: "Provision tenants through Maker-Checker approval, edit metadata, and decommission safely.",
      createButton: "New Tenant",
      createTitle: "Request Tenant Creation (TENANT_CREATE)",
      slug: "Slug",
      displayName: "Display Name",
      isolationMode: "Isolation Mode",
      initialAdminUsername: "Initial Admin Username",
      initialAdminEmail: "Initial Admin Email",
      editButton: "Edit",
      slugInvalid:
        "Slug must be lowercase letters, digits, or hyphens (2-49 chars) and cannot be 'platform' or 'master'.",
      slugRenameOnlyActiveHint: "Slug can only be changed while the tenant status is ACTIVE.",
      slugRenameWarning: (oldSlug, newSlug) =>
        `Changing slug from "${oldSlug}" to "${newSlug}" renames the Keycloak Realm and OIDC Issuer (/realms/${newSlug}). Connected applications must update their OIDC Issuer accordingly.`,
      confirmRenameSlugTitle: "Confirm tenant slug change",
      confirmRenameSlugBody: (oldSlug, newSlug) =>
        `Rename tenant slug from "${oldSlug}" to "${newSlug}"? This renames the Keycloak Realm, updates the OIDC Issuer (/realms/${newSlug}), and requires fresh Step-Up MFA. Applications connected to "${oldSlug}" must update their Issuer configuration.`,
      confirmRenameSlugButton: "Confirm Rename",
      decommissionButton: "Request Decommission",
      finalizeDecommissionButton: "Finalize Decommission",
      confirmDecommissionTitle: "Confirm tenant decommission request",
      confirmDecommissionBody: (slug) =>
        `Submit a 4-eyes approval request to decommission tenant "${slug}"? Once approved, sign-ins to this realm will be disabled.`,
      confirmFinalizeTitle: "Confirm permanent tenant removal",
      confirmFinalizeBody: (slug) =>
        `Finalize decommissioning and permanently remove the Keycloak realm and Vault secrets for "${slug}"? This cannot be undone.`,
      approvalCreated: "Tenant approval request created",
      updatedSuccess: "Tenant updated successfully",
      decommissionRequested: "Tenant decommission requested",
      finalizedSuccess: "Finalize decommission processed"
    },
    apps: {
      title: "Applications & IP/CIDR Registry",
      subtitle: "Register OIDC clients, execute one-time secret handoff, and cut over IP/CIDR safely.",
      registerButton: "Register App",
      registerTitle: "Request App Registration (APP_REGISTER)",
      appCode: "App Code",
      environment: "Environment",
      clientId: "Client ID (optional)",
      displayName: "Display Name",
      ownerEmail: "Owner Email",
      fqdn: "FQDN",
      redirectUris: "Redirect URIs (one per line)",
      logoutUri: "Logout URI",
      backchannelLogoutUri: "Back-channel Logout URI",
      serviceCidrs: "Service CIDRs (comma-separated)",
      egressCidrs: "Egress CIDRs (optional)",
      port: "Port",
      healthPath: "Health Path",
      probeExemptNa: "Probe Exempt (N/A)",
      sharedVipApproved: "Shared VIP Approved",
      finalizeRegistration: "Finalize Registration",
      promotePilot: "Promote Pilot",
      activate: "Activate",
      secretHandoff: "One-Time Secret",
      secretAlreadyHandedOff: "Secret Handed Off",
      secretModalTitle: "One-Time Client Secret Handoff",
      secretModalWarning:
        "SECURITY WARNING: This client secret is displayed ONLY ONCE and cannot be retrieved again after closing this dialog. Copy and store it in your application Vault immediately.",
      clientSecretLabel: "Client Secret",
      issuerLabel: "OIDC Issuer",
      ipChangeButton: "Change IP/CIDR",
      ipChangeTitle: "Request IP/CIDR Change (APP_IP_CHANGE)",
      activeIpLabel: "Active IP/CIDR",
      stagedIpLabel: "Staged IP/CIDR",
      cutoverButton: "Cutover",
      rollbackButton: "Rollback",
      offboardButton: "Request Offboard",
      finalizeOffboardButton: "Finalize Offboard",
      probeLabel: "Probe",
      confirmCutoverTitle: "Confirm IP/CIDR cutover",
      confirmCutoverBody: (appName) =>
        `Promote the STAGED IP/CIDR configuration to ACTIVE for "${appName}" and retire the current active range?`,
      confirmRollbackTitle: "Confirm IP/CIDR rollback",
      confirmRollbackBody: (appName) =>
        `Discard the STAGED IP/CIDR configuration for "${appName}" and keep the current ACTIVE configuration?`,
      confirmOffboardTitle: "Confirm application offboard request",
      confirmOffboardBody: (appName) =>
        `Submit a 4-eyes approval request to detach "${appName}" from Enterprise SSO?`,
      confirmFinalizeOffboardTitle: "Confirm permanent application removal",
      confirmFinalizeOffboardBody: (appName) =>
        `Remove the OIDC client and secret for "${appName}"? Local application business data will remain untouched.`
    },
    users: {
      title: "User Directory",
      subtitle:
        "HRM is the authoritative source (read-only profile); only LOCAL exception accounts are directly editable.",
      hrmNotice:
        "HRM-sourced identities are synchronized automatically (email/name read-only). Admins can still revoke sessions, reset MFA, toggle legal hold, or request deletion.",
      createLocalButton: "Create LOCAL User",
      createLocalTitle: "Create LOCAL Exception Account",
      employeeCode: "Employee Code",
      email: "Email",
      firstName: "First Name",
      lastName: "Last Name",
      fullName: "Full Name",
      source: "Identity Source",
      hrmReadOnlyBadge: "HRM · Read-only",
      localEditableBadge: "LOCAL · Editable",
      editProfile: "Edit Profile",
      editProfileTitle: "Edit LOCAL Account Profile",
      toggleLegalHold: "Toggle Legal Hold",
      revokeSessions: "Revoke Sessions",
      resetMfa: "Reset MFA",
      requestDelete: "Request Delete",
      finalizeDelete: "Finalize Delete",
      sessionsRevoked: "All active sessions revoked",
      mfaReset: "User MFA reset completed",
      deleteRequested: "User deletion approval requested",
      confirmRevokeTitle: "Confirm session revocation",
      confirmRevokeBody: (code) =>
        `Immediately revoke all active SSO sessions for "${code}" and publish a SESSION_REVOKED event?`,
      confirmResetMfaTitle: "Confirm MFA reset",
      confirmResetMfaBody: (code) =>
        `Reset MFA and revoke active sessions for "${code}"? The user will be required to re-enroll MFA on next login.`,
      confirmDeleteTitle: "Confirm user deletion request",
      confirmDeleteBody: (code) =>
        `Submit a 4-eyes approval request to delete "${code}" from SSO?`,
      confirmFinalizeDeleteTitle: "Confirm permanent user deletion",
      confirmFinalizeDeleteBody: (code) =>
        `Permanently delete "${code}" in Keycloak and anonymize personal data in Management DB?`
    },
    approvals: {
      title: "Maker-Checker Approvals",
      subtitle: "Separation of Duties (SoD) enforced: requesters cannot approve their own requests.",
      pendingTab: "Pending",
      decidedTab: "Decided",
      actionType: "Action Type",
      requester: "Requester",
      approver: "Approver",
      operationId: "Operation ID",
      payloadPreview: "Payload Preview (JSON)",
      reasonLabel: "Approval / rejection reason",
      reasonPlaceholder: "Enter approval or rejection reason...",
      approveButton: "Approve",
      rejectButton: "Reject",
      sodDisabledHint: "Disabled by Separation of Duties (SoD): you initiated this request.",
      approvedSuccess: "Approval request approved",
      rejectedSuccess: "Approval request rejected"
    },
    auditDlq: {
      title: "Audit Logs & Outbox / DLQ",
      subtitle: "Trace actions by operationId/correlationId and inspect per-app delivery ACKs.",
      auditTab: "Audit Logs",
      outboxTab: "Outbox & DLQ",
      operationIdLabel: "Operation ID",
      correlationIdLabel: "Correlation ID",
      operationIdPlaceholder: "Filter by Operation ID...",
      correlationIdPlaceholder: "Filter by Correlation ID...",
      searchButton: "Search",
      actor: "Actor",
      action: "Action",
      target: "Target",
      outcome: "Outcome",
      timestamp: "Timestamp",
      eventId: "Event ID",
      eventType: "Event Type",
      attempts: "Attempts",
      deliveries: "Per-App Delivery ACKs",
      retryButton: "Retry",
      retriedSuccess: "Outbox event reset to PENDING",
      statusFilter: "Status",
      allStatuses: "All"
    },
    hrmSimulator: {
      title: "HRM Event Simulator (Dev Only)",
      subtitle: "Dispatch synthetic HRM identity lifecycle events to test sync & outbox fan-out.",
      devWarning:
        "Available only in the dev Spring profile. Production accepts HMAC-signed HRM webhooks directly.",
      tenantSlug: "Tenant Slug",
      employeeCode: "Employee Code",
      eventType: "HRM Event Type",
      sourceVersion: "Source Version",
      email: "Email",
      firstName: "First Name",
      lastName: "Last Name",
      idempotencyKey: "Idempotency-Key (optional)",
      sendEvent: "Send Simulated Event",
      resultTitle: "HRM Sync Result"
    }
  }
};
