export type Locale = "vi" | "en";

export interface Messages {
  app: {
    brandTitle: string;
    brandSubtitle: string;
    globalScope: string;
    tenantScope: string;
    switchLang: string;
    lightTheme: string;
    darkTheme: string;
    themeToggleLabel: string;
    loadingSession: string;
    sessionError: string;
    stepUpTitle: string;
    stepUpDescription: (maxAge: number) => string;
    stepUpReauthButton: string;
    dismiss: string;
    logout: string;
    loginTitle: string;
    loginSubtitle: string;
    loginBrandHeadline: string;
    loginBrandDescription: string;
    loginCompanyIdLabel: string;
    loginCompanyIdPlaceholder: string;
    loginCompanyIdRemembered: string;
    loginCompanyIdClear: string;
    loginPrimaryButton: string;
    loginContinueWithCompany: string;
    loginAdminFallbackHint: string;
    loginLoggedOutNotice: string;
    loginAuthError: string;
    loginSessionExpiredError: string;
    loginFooterHint: string;
    navCoreGroup: string;
    navDirectoryGroup: string;
    navGovernanceGroup: string;
    toggleNavigation: string;
  };
  nav: {
    dashboard: string;
    tenants: string;
    governance: string;
    apps: string;
    users: string;
    approvals: string;
    auditDlq: string;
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
    legalHoldHint: string;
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
    unitId: string;
    unitIdAutoNote: string;
    unitIdOptionalLabel: string;
    unitIdOptionalPlaceholder: string;
    advancedSection: string;
    displayName: string;
    isolationMode: string;
    initialAdminUsername: string;
    initialAdminEmail: string;
    editButton: string;
    slugInvalid: string;
    slugRenameOnlyActiveHint: string;
    slugRenameWarning: (oldId: string, newId: string) => string;
    confirmRenameSlugTitle: string;
    confirmRenameSlugBody: (oldId: string, newId: string) => string;
    confirmRenameSlugButton: string;
    decommissionButton: string;
    finalizeDecommissionButton: string;
    confirmDecommissionTitle: string;
    confirmDecommissionBody: (name: string) => string;
    confirmFinalizeTitle: string;
    confirmFinalizeBody: (name: string) => string;
    approvalCreated: string;
    updatedSuccess: string;
    decommissionRequested: string;
    finalizedSuccess: string;
    hrmColumn: string;
    hrmConfiguredBadge: string;
    hrmDisabledBadge: string;
    hrmUnconfiguredBadge: string;
    hrmConfigButton: string;
    hrmConfigTitle: string;
    hrmBaseUrlLabel: string;
    hrmBaseUrlHint: string;
    hrmIntervalLabel: string;
    hrmIntervalHint: string;
    hrmEnabledLabel: string;
    hrmEnabledHint: string;
    hrmRotateSecretLabel: string;
    hrmRotateSecretHint: string;
    hrmSavedSuccess: string;
    hrmOneTimeSecretTitle: string;
    hrmOneTimeSecretWarning: string;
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
    advancedNetworkSection: string;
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
    hrmAuthoritativeTitle: string;
    hrmAuthoritativeNotice: string;
    hrmSyncNowButton: string;
    hrmSyncing: string;
    hrmSyncSuccess: (created: number, updated: number, disabled: number, enabled: number) => string;
    hrmLastSyncLabel: string;
    hrmNeverSynced: string;
    hrmIntervalHint: (minutes: number) => string;
    hrmConnectedBadge: string;
    hrmFailedBadge: string;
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
  governance: {
    title: string;
    subtitle: string;
    selectTenant: string;
    modeNoApps: string;
    modeSingleApp: string;
    modeSingleAppDesc: string;
    modeMultiApp: string;
    modeMultiAppDesc: string;
    ownerSectionTitle: string;
    ownerNotAssigned: string;
    provisionOwnerButton: string;
    provisionOwnerTitle: string;
    entitlementsTitle: string;
    entitlementsSubtitle: string;
    configurePackageButton: string;
    configurePackageTitle: (productName: string) => string;
    delegateAdminsButton: string;
    delegateAdminsTitle: (productName: string) => string;
    productEnabledLabel: string;
    enabledBadge: string;
    disabledBadge: string;
    implicitOwnerBadge: string;
    autoInheritedBadge: string;
    noAppAdminYet: string;
    singleAppLockedHint: string;
    coreHrmTitle: string;
    coreHrmSubtitle: string;
    addEmployeeButton: string;
    addEmployeeTitle: string;
    manageGrantsButton: string;
    manageGrantsTitle: (fullName: string) => string;
    appRoleLabel: string;
    grantActiveLabel: string;
    ceilingHint: string;
    savedSuccess: string;
    ownerProvisionedSuccess: string;
    employeeCreatedSuccess: string;
    noEntitledAppsForGrant: string;
  };
}

export const messages: Record<Locale, Messages> = {
  vi: {
    app: {
      brandTitle: "QTS SSO",
      brandSubtitle: "Quản lý tài khoản & đăng nhập",
      globalScope: "Toàn hệ thống",
      tenantScope: "Đơn vị",
      switchLang: "EN",
      lightTheme: "Sáng",
      darkTheme: "Tối",
      themeToggleLabel: "Chuyển giao diện Sáng / Tối",
      loadingSession: "Đang kiểm tra phiên đăng nhập",
      sessionError: "Không thể kết nối máy chủ xác thực. Vui lòng thử tải lại trang.",
      stepUpTitle: "Cần xác nhận lại bảo mật",
      stepUpDescription: (maxAge) =>
        `Thao tác quan trọng này yêu cầu bạn vừa xác thực trong vòng ${Math.round(
          maxAge / 60
        )} phút gần nhất (${maxAge} giây). Vui lòng xác nhận lại để tiếp tục.`,
      stepUpReauthButton: "Xác nhận lại ngay",
      dismiss: "Đóng",
      logout: "Đăng xuất",
      loginTitle: "Đăng nhập",
      loginSubtitle: "Nhập ID công ty để chuyển đến màn hình xác thực của đơn vị.",
      loginBrandHeadline: "Một tài khoản cho toàn bộ hệ sinh thái QTS",
      loginBrandDescription:
        "Truy cập tập trung vào quản trị đơn vị và các ứng dụng nội bộ bằng phiên đăng nhập an toàn, đồng nhất.",
      loginCompanyIdLabel: "ID công ty",
      loginCompanyIdPlaceholder: "Ví dụ: dv-1001",
      loginCompanyIdRemembered: "Đã điền sẵn từ lần đăng nhập trước.",
      loginCompanyIdClear: "Xóa",
      loginPrimaryButton: "Đăng nhập quản trị QTS",
      loginContinueWithCompany: "Tiếp tục đăng nhập",
      loginAdminFallbackHint: "Quản trị viên trung tâm QTS có thể để trống ID công ty và tiếp tục ngay.",
      loginLoggedOutNotice: "Bạn đã đăng xuất hoàn toàn khỏi QTS SSO.",
      loginAuthError: "Không thể đăng nhập. Hãy kiểm tra lại ID công ty hoặc liên hệ bộ phận hỗ trợ.",
      loginSessionExpiredError:
        "Phiên đăng nhập trước đó đã hết thời gian chờ. Vui lòng bấm tiếp tục để bắt đầu đăng nhập mới.",
      loginFooterHint: "QTS Group",
      navCoreGroup: "Vận hành",
      navDirectoryGroup: "Quản lý",
      navGovernanceGroup: "Giám sát",
      toggleNavigation: "Mở menu điều hướng"
    },
    nav: {
      dashboard: "Tổng quan",
      tenants: "Đơn vị",
      governance: "Gói & Phân quyền",
      apps: "Ứng dụng kết nối",
      users: "Người dùng",
      approvals: "Phê duyệt yêu cầu",
      auditDlq: "Lịch sử & Đồng bộ"
    },
    common: {
      refresh: "Làm mới",
      loading: "Đang tải",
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
      legalHold: "Khóa chống xóa",
      legalHoldHint: "Ngăn xóa dữ liệu khi cần lưu trữ đối chiếu",
      yes: "Đang bật",
      no: "Không"
    },
    dashboard: {
      title: "Tổng quan hệ thống",
      subtitle: "Theo dõi nhanh các đơn vị, ứng dụng đang kết nối và yêu cầu chờ xử lý.",
      attentionHeading: "Cần xử lý",
      attentionClear: "Hệ thống hoạt động ổn định, không có yêu cầu chờ duyệt hay lỗi đồng bộ.",
      openApprovalsAction: "Xem yêu cầu chờ duyệt",
      openAuditAction: "Kiểm tra lỗi đồng bộ",
      tenantsCard: "Đơn vị",
      activeLabel: "Đang hoạt động",
      appsCard: "Ứng dụng kết nối",
      pendingApprovalsCard: "Yêu cầu chờ duyệt",
      outboxCard: "Hàng đợi sự kiện nội bộ",
      pendingShort: "Đang chờ",
      failedShort: "Gặp lỗi",
      deliveriesCard: "Chờ gửi tới ứng dụng",
      dlqShort: "Lỗi cần xử lý"
    },
    tenants: {
      title: "Quản lý Đơn vị",
      subtitle: "Tạo mới, cập nhật thông tin và quản lý trạng thái hoạt động của từng đơn vị thành viên.",
      createButton: "Thêm đơn vị mới",
      createTitle: "Tạo đơn vị mới",
      unitId: "ID đơn vị",
      unitIdAutoNote: "ID đơn vị (ví dụ dv-1001) được hệ thống tự động cấp để quản lý thống nhất.",
      unitIdOptionalLabel: "ID đơn vị tùy chọn (để trống để tự sinh)",
      unitIdOptionalPlaceholder: "Để trống để hệ thống tự tạo (VD: dv-1001)",
      advancedSection: "Tùy chọn kỹ thuật nâng cao",
      displayName: "Tên đơn vị",
      isolationMode: "Mô hình triển khai",
      initialAdminUsername: "Tên đăng nhập quản trị đầu tiên",
      initialAdminEmail: "Email quản trị đầu tiên",
      editButton: "Chỉnh sửa",
      slugInvalid:
        "ID đơn vị chỉ gồm chữ thường, số và dấu gạch ngang (2–49 ký tự), không dùng 'platform' hoặc 'master'.",
      slugRenameOnlyActiveHint: "Chỉ thay đổi được ID khi đơn vị đang hoạt động.",
      slugRenameWarning: (oldId, newId) =>
        `Đổi ID đơn vị từ "${oldId}" sang "${newId}" sẽ cập nhật đường dẫn xác thực sang /realms/${newId}. Các ứng dụng đang kết nối tới đơn vị này cần cập nhật lại cấu hình tương ứng.`,
      confirmRenameSlugTitle: "Xác nhận đổi ID đơn vị",
      confirmRenameSlugBody: (oldId, newId) =>
        `Bạn có chắc muốn đổi ID đơn vị từ "${oldId}" sang "${newId}"? Thao tác này yêu cầu xác nhận lại bảo mật và các ứng dụng đang kết nối sẽ cần cập nhật lại đường dẫn xác thực.`,
      confirmRenameSlugButton: "Xác nhận đổi ID",
      decommissionButton: "Ngừng hoạt động",
      finalizeDecommissionButton: "Xóa vĩnh viễn",
      confirmDecommissionTitle: "Xác nhận ngừng hoạt động đơn vị",
      confirmDecommissionBody: (name) =>
        `Gửi yêu cầu ngừng hoạt động đơn vị "${name}"? Sau khi được một quản trị viên khác phê duyệt, người dùng của đơn vị sẽ không thể đăng nhập.`,
      confirmFinalizeTitle: "Xác nhận xóa vĩnh viễn đơn vị",
      confirmFinalizeBody: (name) =>
        `Xóa vĩnh viễn toàn bộ cấu hình đăng nhập và khóa bảo mật của đơn vị "${name}"? Thao tác này không thể hoàn tác.`,
      approvalCreated: "Đã gửi yêu cầu tạo đơn vị (chờ phê duyệt)",
      updatedSuccess: "Đã lưu thay đổi thông tin đơn vị",
      decommissionRequested: "Đã gửi yêu cầu ngừng hoạt động đơn vị",
      finalizedSuccess: "Đã hoàn tất xóa đơn vị",
      hrmColumn: "HRM QSystem",
      hrmConfiguredBadge: "Đang đồng bộ",
      hrmDisabledBadge: "Tạm dừng",
      hrmUnconfiguredBadge: "Chưa gắn",
      hrmConfigButton: "Kết nối HRM",
      hrmConfigTitle: "Cấu hình HRM QSystem riêng (Silo)",
      hrmBaseUrlLabel: "Địa chỉ QSystem API (URL nội bộ hoặc HTTPS)",
      hrmBaseUrlHint: "Ví dụ: http://qsystem-cty-a-api:3001 hoặc https://cty-a.qsystem.vn",
      hrmIntervalLabel: "Chu kỳ tự động đối soát (giây)",
      hrmIntervalHint: "Từ 30 đến 86400 giây (mặc định 300 giây = 5 phút).",
      hrmEnabledLabel: "Bật đồng bộ HRM tự động",
      hrmEnabledHint: "SSO sẽ tự đối soát danh bạ nhân sự từ Silo QSystem của đơn vị này.",
      hrmRotateSecretLabel: "Tạo lại khóa HMAC riêng cho đơn vị",
      hrmRotateSecretHint: "Khóa cũ sẽ ngừng hiệu lực ngay; cần cập nhật vào file sso_hrm_hmac_secret của Silo.",
      hrmSavedSuccess: "Đã lưu cấu hình kết nối HRM QSystem cho đơn vị",
      hrmOneTimeSecretTitle: "Khóa ký HMAC riêng (chỉ hiển thị 1 lần)",
      hrmOneTimeSecretWarning:
        "Hãy sao chép ngay khóa này vào file secrets/sso_hrm_hmac_secret của Silo QSystem tương ứng. Đóng hộp thoại sẽ không thể xem lại."
    },
    apps: {
      title: "Ứng dụng kết nối",
      subtitle: "Quản lý các phần mềm nội bộ sử dụng đăng nhập chung QTS SSO và địa chỉ máy chủ kết nối.",
      registerButton: "Kết nối ứng dụng mới",
      registerTitle: "Đăng ký kết nối ứng dụng",
      appCode: "Mã ứng dụng",
      environment: "Môi trường",
      clientId: "Mã Client (tự động nếu để trống)",
      displayName: "Tên ứng dụng",
      ownerEmail: "Email người phụ trách",
      fqdn: "Tên miền ứng dụng",
      redirectUris: "Địa chỉ quay về sau đăng nhập (mỗi dòng 1 link)",
      logoutUri: "Địa chỉ sau đăng xuất",
      backchannelLogoutUri: "Địa chỉ nhận lệnh đăng xuất tự động",
      serviceCidrs: "Dải IP máy chủ (phân tách dấu phẩy)",
      egressCidrs: "Dải IP chiều đi (tùy chọn)",
      port: "Cổng dịch vụ",
      healthPath: "Đường dẫn kiểm tra trạng thái",
      probeExemptNa: "Bỏ qua kiểm tra kết nối tự động",
      sharedVipApproved: "Dùng chung IP cân bằng tải",
      advancedNetworkSection: "Cấu hình mạng & bảo mật nâng cao (cho IT)",
      finalizeRegistration: "Hoàn tất kết nối",
      promotePilot: "Chuyển sang thử nghiệm",
      activate: "Đưa vào sử dụng",
      secretHandoff: "Lấy mã kết nối (1 lần)",
      secretAlreadyHandedOff: "Đã bàn giao mã kết nối",
      secretModalTitle: "Mã kết nối ứng dụng (chỉ hiện 1 lần)",
      secretModalWarning:
        "Lưu ý bảo mật: Mã bí mật này chỉ hiển thị duy nhất một lần và không thể xem lại sau khi đóng. Hãy sao chép và lưu vào cấu hình bảo mật của ứng dụng ngay.",
      clientSecretLabel: "Mã bí mật (Client Secret)",
      issuerLabel: "Đường dẫn xác thực (Issuer)",
      ipChangeButton: "Cập nhật IP",
      ipChangeTitle: "Yêu cầu thay đổi địa chỉ IP máy chủ",
      activeIpLabel: "IP đang hoạt động",
      stagedIpLabel: "IP mới chờ áp dụng",
      cutoverButton: "Áp dụng IP mới",
      rollbackButton: "Giữ nguyên IP cũ",
      offboardButton: "Ngắt kết nối",
      finalizeOffboardButton: "Xóa kết nối",
      probeLabel: "Kiểm tra",
      confirmCutoverTitle: "Xác nhận áp dụng IP mới",
      confirmCutoverBody: (appName) =>
        `Chuyển ứng dụng "${appName}" sang sử dụng cấu hình IP mới và ngừng dải IP cũ?`,
      confirmRollbackTitle: "Xác nhận hủy cấu hình IP mới",
      confirmRollbackBody: (appName) =>
        `Hủy cấu hình IP chờ áp dụng của ứng dụng "${appName}" và giữ nguyên cấu hình đang chạy?`,
      confirmOffboardTitle: "Xác nhận ngắt kết nối ứng dụng",
      confirmOffboardBody: (appName) =>
        `Gửi yêu cầu ngắt kết nối đăng nhập QTS SSO của ứng dụng "${appName}"?`,
      confirmFinalizeOffboardTitle: "Xác nhận xóa kết nối ứng dụng",
      confirmFinalizeOffboardBody: (appName) =>
        `Xóa vĩnh viễn cấu hình đăng nhập và mã kết nối của "${appName}"? Dữ liệu nghiệp vụ bên trong ứng dụng không bị ảnh hưởng.`
    },
    users: {
      title: "Quản lý Người dùng",
      subtitle: "Quản lý tài khoản đăng nhập, thu hồi phiên làm việc và đặt lại xác thực 2 bước.",
      hrmNotice:
        "Tài khoản đồng bộ từ Nhân sự (HRM) tự động cập nhật họ tên và email. Bạn vẫn có thể đăng xuất khẩn cấp, đặt lại mã xác thực 2 bước hoặc bật khóa chống xóa.",
      createLocalButton: "Tạo tài khoản mới",
      createLocalTitle: "Tạo tài khoản đăng nhập riêng",
      employeeCode: "Mã nhân sự",
      email: "Email công việc",
      firstName: "Tên",
      lastName: "Họ và tên đệm",
      fullName: "Họ và tên",
      source: "Nguồn tài khoản",
      hrmReadOnlyBadge: "Từ Nhân sự (HRM)",
      localEditableBadge: "Tài khoản riêng",
      editProfile: "Sửa thông tin",
      editProfileTitle: "Chỉnh sửa thông tin tài khoản",
      toggleLegalHold: "Đổi khóa chống xóa",
      revokeSessions: "Đăng xuất mọi nơi",
      resetMfa: "Đặt lại xác thực 2 bước",
      requestDelete: "Yêu cầu xóa",
      finalizeDelete: "Xóa vĩnh viễn",
      sessionsRevoked: "Đã đăng xuất tài khoản khỏi tất cả thiết bị",
      mfaReset: "Đã đặt lại xác thực 2 bước cho người dùng",
      deleteRequested: "Đã gửi yêu cầu xóa tài khoản (chờ phê duyệt)",
      confirmRevokeTitle: "Xác nhận đăng xuất khỏi mọi thiết bị",
      confirmRevokeBody: (code) =>
        `Buộc đăng xuất ngay toàn bộ phiên đang hoạt động của tài khoản "${code}" trên tất cả ứng dụng?`,
      confirmResetMfaTitle: "Xác nhận đặt lại xác thực 2 bước",
      confirmResetMfaBody: (code) =>
        `Đặt lại ứng dụng xác thực 2 bước của "${code}"? Người dùng sẽ cần quét lại mã QR ở lần đăng nhập tiếp theo.`,
      confirmDeleteTitle: "Xác nhận yêu cầu xóa tài khoản",
      confirmDeleteBody: (code) =>
        `Gửi yêu cầu phê duyệt xóa tài khoản "${code}" khỏi hệ thống QTS SSO?`,
      confirmFinalizeDeleteTitle: "Xác nhận xóa vĩnh viễn tài khoản",
      confirmFinalizeDeleteBody: (code) =>
        `Xóa vĩnh viễn tài khoản "${code}" và ẩn thông tin cá nhân liên quan? Thao tác này không thể hoàn tác.`,
      hrmAuthoritativeTitle: "HRM QSystem là nguồn dữ liệu nhân sự trung tâm",
      hrmAuthoritativeNotice:
        "Tạo, sửa và khóa nhân sự được thực hiện trực tiếp tại HRM QSystem và đồng bộ tự động sang QTS SSO. Trên SSO Portal chỉ giữ thao tác bảo mật (đăng xuất khẩn cấp, đặt lại 2FA, khóa chống xóa).",
      hrmSyncNowButton: "Đồng bộ HRM ngay",
      hrmSyncing: "Đang đồng bộ HRM...",
      hrmSyncSuccess: (created, updated, disabled, enabled) =>
        `Đã đồng bộ HRM QSystem (tạo mới: ${created}, cập nhật: ${updated}, khóa: ${disabled}, mở lại: ${enabled}).`,
      hrmLastSyncLabel: "Lần đồng bộ gần nhất",
      hrmNeverSynced: "Chưa đồng bộ",
      hrmIntervalHint: (minutes) => `Tự động đối soát mỗi ${minutes} phút`,
      hrmConnectedBadge: "Đang đồng bộ QSystem HRM",
      hrmFailedBadge: "Lỗi đồng bộ HRM"
    },
    approvals: {
      title: "Phê duyệt yêu cầu",
      subtitle: "Các thay đổi quan trọng cần một quản trị viên khác kiểm tra và duyệt trước khi áp dụng.",
      pendingTab: "Chờ duyệt",
      decidedTab: "Đã xử lý",
      actionType: "Nội dung yêu cầu",
      requester: "Người tạo",
      approver: "Người duyệt",
      operationId: "Mã yêu cầu",
      payloadPreview: "Chi tiết kỹ thuật",
      reasonLabel: "Ghi chú / Lý do",
      reasonPlaceholder: "Nhập ghi chú phê duyệt hoặc lý do từ chối",
      approveButton: "Phê duyệt",
      rejectButton: "Từ chối",
      sodDisabledHint: "Bạn là người gửi yêu cầu này nên cần một quản trị viên khác phê duyệt.",
      approvedSuccess: "Đã phê duyệt yêu cầu",
      rejectedSuccess: "Đã từ chối yêu cầu"
    },
    auditDlq: {
      title: "Lịch sử & Đồng bộ",
      subtitle: "Theo dõi nhật ký thao tác của quản trị viên và trạng thái đồng bộ dữ liệu tới các ứng dụng.",
      auditTab: "Nhật ký hoạt động",
      outboxTab: "Trạng thái đồng bộ ứng dụng",
      operationIdLabel: "Mã yêu cầu",
      correlationIdLabel: "Mã tra cứu",
      operationIdPlaceholder: "Nhập mã yêu cầu",
      correlationIdPlaceholder: "Nhập mã tra cứu",
      searchButton: "Tìm kiếm",
      actor: "Người thực hiện",
      action: "Thao tác",
      target: "Đối tượng",
      outcome: "Kết quả",
      timestamp: "Thời gian",
      eventId: "Mã sự kiện",
      eventType: "Loại cập nhật",
      attempts: "Lần thử",
      deliveries: "Phản hồi từ ứng dụng",
      retryButton: "Gửi lại",
      retriedSuccess: "Đã đưa sự kiện vào hàng đợi gửi lại",
      statusFilter: "Trạng thái",
      allStatuses: "Tất cả"
    },
    governance: {
      title: "Gói phần mềm, Phân quyền & HRM lõi",
      subtitle:
        "Quản trị phần mềm/module/chức năng được cấp cho doanh nghiệp, chế độ tự động 1 phần mềm ↔ nhiều phần mềm, chỉ định Admin phần mềm và phân quyền nhân sự.",
      selectTenant: "Doanh nghiệp đang quản trị",
      modeNoApps: "Chưa cấp phần mềm",
      modeSingleApp: "Chế độ 1 phần mềm — Chủ doanh nghiệp là Chủ phần mềm",
      modeSingleAppDesc:
        "Doanh nghiệp hiện dùng 1 phần mềm nên Chủ doanh nghiệp tự động là Chủ/Admin trực tiếp. Khi mua thêm phần mềm thứ 2, hệ thống sẽ tự chuyển sang chế độ Đa phần mềm để chỉ định Admin cho từng phần mềm.",
      modeMultiApp: "Chế độ Đa phần mềm — Phân công Admin từng phần mềm",
      modeMultiAppDesc:
        "Doanh nghiệp đang dùng từ 2 phần mềm trở lên. Chủ doanh nghiệp quản trị HRM lõi (thêm/phân quyền nhân sự) và tự chỉ định hoặc bàn giao Admin cho từng phần mềm trong phạm vi gói đã cấp.",
      ownerSectionTitle: "Tài khoản Chủ doanh nghiệp",
      ownerNotAssigned: "Chưa cấp tài khoản Chủ doanh nghiệp cho đơn vị này.",
      provisionOwnerButton: "Cấp tài khoản Chủ doanh nghiệp",
      provisionOwnerTitle: "Cấp 1 tài khoản Chủ doanh nghiệp",
      entitlementsTitle: "Phần mềm, Module & Chức năng được cấp",
      entitlementsSubtitle:
        "Global Admin quyết định trần quyền (phần mềm, module, chức năng). Chủ doanh nghiệp và Admin phần mềm chỉ phân quyền trong phạm vi đã mở.",
      configurePackageButton: "Cấu hình gói & chức năng",
      configurePackageTitle: (productName) => `Cấu hình gói quyền: ${productName}`,
      delegateAdminsButton: "Chỉ định Admin phần mềm",
      delegateAdminsTitle: (productName) => `Chỉ định Admin cho ${productName}`,
      productEnabledLabel: "Bật quyền truy cập phần mềm này cho doanh nghiệp",
      enabledBadge: "Đang cấp phép",
      disabledBadge: "Chưa mở",
      implicitOwnerBadge: "Chủ phần mềm trực tiếp (1 app)",
      autoInheritedBadge: "Tạm giữ từ chế độ 1 phần mềm",
      noAppAdminYet: "Chưa chỉ định Admin phần mềm",
      singleAppLockedHint: "Tự động mở khi doanh nghiệp mua từ 2 phần mềm trở lên",
      coreHrmTitle: "HRM lõi — Danh bạ nhân sự & Phân quyền",
      coreHrmSubtitle:
        "Chủ doanh nghiệp thêm nhân sự mới và cập nhật vai trò, module, chức năng từng nhân sự (tự động đồng bộ xuống QSystem & các phần mềm vệ tinh).",
      addEmployeeButton: "Thêm nhân sự (HRM lõi)",
      addEmployeeTitle: "Thêm nhân sự mới vào doanh nghiệp",
      manageGrantsButton: "Phân quyền phần mềm",
      manageGrantsTitle: (fullName) => `Phân quyền phần mềm: ${fullName}`,
      appRoleLabel: "Vai trò trong phần mềm",
      grantActiveLabel: "Cho phép nhân sự truy cập phần mềm này",
      ceilingHint: "Chỉ hiển thị các module và chức năng mà Global Admin đã mở cho doanh nghiệp.",
      savedSuccess: "Đã lưu cấu hình và đẩy đồng bộ sang các phần mềm vệ tinh.",
      ownerProvisionedSuccess: "Đã cấp tài khoản Chủ doanh nghiệp thành công.",
      employeeCreatedSuccess: "Đã thêm nhân sự mới vào HRM lõi và đồng bộ sang Keycloak.",
      noEntitledAppsForGrant: "Doanh nghiệp chưa được Global Admin mở phần mềm nào."
    }
  },
  en: {
    app: {
      brandTitle: "QTS SSO",
      brandSubtitle: "Account & Sign-in Portal",
      globalScope: "All units",
      tenantScope: "Unit",
      switchLang: "VI",
      lightTheme: "Light",
      darkTheme: "Dark",
      themeToggleLabel: "Switch Light / Dark appearance",
      loadingSession: "Checking your session",
      sessionError: "Unable to reach the authentication server. Please reload the page.",
      stepUpTitle: "Security verification required",
      stepUpDescription: (maxAge) =>
        `This sensitive action requires a recent sign-in within the last ${Math.round(
          maxAge / 60
        )} minutes (${maxAge} seconds). Please verify again to continue.`,
      stepUpReauthButton: "Verify now",
      dismiss: "Close",
      logout: "Sign out",
      loginTitle: "Sign in",
      loginSubtitle: "Enter your company ID to continue to your unit's sign-in page.",
      loginBrandHeadline: "One account for the entire QTS ecosystem",
      loginBrandDescription:
        "Reach unit administration and connected applications through a single secure sign-in session.",
      loginCompanyIdLabel: "Company ID",
      loginCompanyIdPlaceholder: "e.g. dv-1001",
      loginCompanyIdRemembered: "Filled automatically from your last sign-in.",
      loginCompanyIdClear: "Clear",
      loginPrimaryButton: "Sign in as QTS Admin",
      loginContinueWithCompany: "Continue to sign in",
      loginAdminFallbackHint: "QTS Central Administrators can leave Company ID blank and continue directly.",
      loginLoggedOutNotice: "You have signed out completely from QTS SSO.",
      loginAuthError: "Sign-in failed. Check your company ID or contact support.",
      loginSessionExpiredError:
        "Your previous sign-in session expired after being idle. Click continue to start a fresh sign-in.",
      loginFooterHint: "QTS Group",
      navCoreGroup: "Operations",
      navDirectoryGroup: "Management",
      navGovernanceGroup: "Monitoring",
      toggleNavigation: "Toggle navigation"
    },
    nav: {
      dashboard: "Overview",
      tenants: "Units",
      governance: "Packages & Access",
      apps: "Connected Apps",
      users: "Users",
      approvals: "Approvals",
      auditDlq: "Activity & Sync"
    },
    common: {
      refresh: "Refresh",
      loading: "Loading",
      save: "Save changes",
      cancel: "Cancel",
      close: "Close",
      submit: "Submit request",
      confirm: "Confirm",
      copy: "Copy",
      copied: "Copied",
      status: "Status",
      actions: "Actions",
      version: "Version",
      tenant: "Unit",
      allTenants: "All units",
      filterByTenant: "Filter by unit",
      noData: "No records found.",
      legalHold: "Delete lock",
      legalHoldHint: "Prevents deletion while records must be retained",
      yes: "Enabled",
      no: "No"
    },
    dashboard: {
      title: "System Overview",
      subtitle: "Monitor member units, connected applications, and items waiting for action.",
      attentionHeading: "Needs attention",
      attentionClear: "Everything is healthy with no pending approvals or sync errors.",
      openApprovalsAction: "Review approvals",
      openAuditAction: "Inspect sync issues",
      tenantsCard: "Units",
      activeLabel: "Active",
      appsCard: "Connected apps",
      pendingApprovalsCard: "Pending approvals",
      outboxCard: "Internal event queue",
      pendingShort: "Pending",
      failedShort: "Failed",
      deliveriesCard: "Pending app deliveries",
      dlqShort: "Sync errors"
    },
    tenants: {
      title: "Unit Management",
      subtitle: "Create member units, update details, and manage operational status.",
      createButton: "Add new unit",
      createTitle: "Create new unit",
      unitId: "Unit ID",
      unitIdAutoNote: "A short Unit ID (such as dv-1001) is assigned automatically by the system.",
      unitIdOptionalLabel: "Custom Unit ID (leave blank to auto-generate)",
      unitIdOptionalPlaceholder: "Auto-generated (e.g. dv-1001)",
      advancedSection: "Advanced technical options",
      displayName: "Unit name",
      isolationMode: "Deployment model",
      initialAdminUsername: "Initial admin username",
      initialAdminEmail: "Initial admin email",
      editButton: "Edit",
      slugInvalid:
        "Unit ID must use lowercase letters, digits, or hyphens (2–49 chars) and cannot be 'platform' or 'master'.",
      slugRenameOnlyActiveHint: "Unit ID can only be edited while the unit is Active.",
      slugRenameWarning: (oldId, newId) =>
        `Changing Unit ID from "${oldId}" to "${newId}" updates the sign-in URL to /realms/${newId}. Connected apps must update their issuer URL.`,
      confirmRenameSlugTitle: "Confirm Unit ID change",
      confirmRenameSlugBody: (oldId, newId) =>
        `Change Unit ID from "${oldId}" to "${newId}"? This requires fresh security verification and connected apps will need to update their sign-in URL.`,
      confirmRenameSlugButton: "Confirm change",
      decommissionButton: "Deactivate",
      finalizeDecommissionButton: "Delete permanently",
      confirmDecommissionTitle: "Confirm unit deactivation",
      confirmDecommissionBody: (name) =>
        `Submit a request to deactivate "${name}"? Once approved by another admin, sign-ins for this unit will stop.`,
      confirmFinalizeTitle: "Confirm permanent unit deletion",
      confirmFinalizeBody: (name) =>
        `Permanently remove sign-in data and security keys for "${name}"? This cannot be undone.`,
      approvalCreated: "Unit creation request submitted for approval",
      updatedSuccess: "Unit updated successfully",
      decommissionRequested: "Unit deactivation request submitted",
      finalizedSuccess: "Unit deletion completed",
      hrmColumn: "QSystem HRM",
      hrmConfiguredBadge: "Synced",
      hrmDisabledBadge: "Paused",
      hrmUnconfiguredBadge: "Not linked",
      hrmConfigButton: "Link HRM",
      hrmConfigTitle: "Dedicated QSystem HRM Silo Configuration",
      hrmBaseUrlLabel: "QSystem API Base URL",
      hrmBaseUrlHint: "Example: http://qsystem-cty-a-api:3001 or https://cty-a.qsystem.vn",
      hrmIntervalLabel: "Auto-reconcile interval (seconds)",
      hrmIntervalHint: "Between 30 and 86400 seconds (default 300s = 5 minutes).",
      hrmEnabledLabel: "Enable automatic HRM sync",
      hrmEnabledHint: "SSO will continuously reconcile employee accounts from this enterprise's QSystem Silo.",
      hrmRotateSecretLabel: "Rotate dedicated HMAC secret",
      hrmRotateSecretHint: "Invalidates the previous key immediately; update the Silo's sso_hrm_hmac_secret file.",
      hrmSavedSuccess: "Saved QSystem HRM connection for this unit",
      hrmOneTimeSecretTitle: "Dedicated HMAC signing key (shown once)",
      hrmOneTimeSecretWarning:
        "Copy this secret into the Silo's secrets/sso_hrm_hmac_secret file now. You will not be able to view it again after closing."
    },
    apps: {
      title: "Connected Applications",
      subtitle: "Manage internal apps using QTS SSO sign-in and their server addresses.",
      registerButton: "Connect app",
      registerTitle: "Connect a new application",
      appCode: "App code",
      environment: "Environment",
      clientId: "Client ID (auto if blank)",
      displayName: "App name",
      ownerEmail: "Owner email",
      fqdn: "App domain",
      redirectUris: "Sign-in callback URLs (one per line)",
      logoutUri: "Post-logout URL",
      backchannelLogoutUri: "Automatic logout endpoint",
      serviceCidrs: "Server IP ranges (comma-separated)",
      egressCidrs: "Outbound IP ranges (optional)",
      port: "Service port",
      healthPath: "Health check path",
      probeExemptNa: "Skip automatic connection probe",
      sharedVipApproved: "Shared load balancer IP",
      advancedNetworkSection: "Advanced network & security settings (IT)",
      finalizeRegistration: "Complete setup",
      promotePilot: "Move to pilot",
      activate: "Activate",
      secretHandoff: "Get connection secret (1x)",
      secretAlreadyHandedOff: "Secret retrieved",
      secretModalTitle: "One-time connection secret",
      secretModalWarning:
        "Security notice: This secret is shown only once and cannot be retrieved after closing. Copy and store it in your application configuration immediately.",
      clientSecretLabel: "Client Secret",
      issuerLabel: "Sign-in URL (Issuer)",
      ipChangeButton: "Update IP",
      ipChangeTitle: "Request server IP change",
      activeIpLabel: "Active IP",
      stagedIpLabel: "Pending IP",
      cutoverButton: "Apply new IP",
      rollbackButton: "Keep current IP",
      offboardButton: "Disconnect",
      finalizeOffboardButton: "Remove connection",
      probeLabel: "Check",
      confirmCutoverTitle: "Confirm IP switch",
      confirmCutoverBody: (appName) =>
        `Switch "${appName}" to the new server IP configuration and retire the old range?`,
      confirmRollbackTitle: "Confirm IP rollback",
      confirmRollbackBody: (appName) =>
        `Discard the pending IP update for "${appName}" and keep the active configuration?`,
      confirmOffboardTitle: "Confirm app disconnect",
      confirmOffboardBody: (appName) =>
        `Submit a request to disconnect "${appName}" from QTS SSO?`,
      confirmFinalizeOffboardTitle: "Confirm permanent app removal",
      confirmFinalizeOffboardBody: (appName) =>
        `Remove the SSO connection and secret for "${appName}"? Business data inside the app remains untouched.`
    },
    users: {
      title: "User Directory",
      subtitle: "Manage user sign-in accounts, sign out active sessions, and reset two-step verification.",
      hrmNotice:
        "Accounts synced from HR (HRM) update name and email automatically. You can still sign out sessions, reset two-step verification, or toggle the delete lock.",
      createLocalButton: "Create user",
      createLocalTitle: "Create standalone account",
      employeeCode: "Employee ID",
      email: "Work email",
      firstName: "First name",
      lastName: "Last name",
      fullName: "Full name",
      source: "Account source",
      hrmReadOnlyBadge: "From HR (HRM)",
      localEditableBadge: "Standalone",
      editProfile: "Edit info",
      editProfileTitle: "Edit account details",
      toggleLegalHold: "Toggle delete lock",
      revokeSessions: "Sign out everywhere",
      resetMfa: "Reset 2-step auth",
      requestDelete: "Request delete",
      finalizeDelete: "Delete permanently",
      sessionsRevoked: "Signed out across all active devices",
      mfaReset: "Two-step verification has been reset",
      deleteRequested: "Account deletion request submitted for approval",
      confirmRevokeTitle: "Confirm sign out everywhere",
      confirmRevokeBody: (code) =>
        `Immediately end all active sessions for "${code}" across every connected app?`,
      confirmResetMfaTitle: "Confirm 2-step auth reset",
      confirmResetMfaBody: (code) =>
        `Reset two-step verification for "${code}"? They will scan a new QR code on next sign-in.`,
      confirmDeleteTitle: "Confirm account deletion request",
      confirmDeleteBody: (code) =>
        `Submit a request to delete "${code}" from QTS SSO?`,
      confirmFinalizeDeleteTitle: "Confirm permanent account deletion",
      confirmFinalizeDeleteBody: (code) =>
        `Permanently remove "${code}" and anonymize personal data? This cannot be undone.`,
      hrmAuthoritativeTitle: "QSystem HRM is the authoritative employee directory",
      hrmAuthoritativeNotice:
        "Employee creation, profile updates, and offboarding are managed in QSystem HRM and synced automatically to QTS SSO. Manual user creation and profile edits are disabled here.",
      hrmSyncNowButton: "Sync HRM now",
      hrmSyncing: "Syncing HRM...",
      hrmSyncSuccess: (created, updated, disabled, enabled) =>
        `Synced from QSystem HRM (created: ${created}, updated: ${updated}, disabled: ${disabled}, re-enabled: ${enabled}).`,
      hrmLastSyncLabel: "Last synced",
      hrmNeverSynced: "Not synced yet",
      hrmIntervalHint: (minutes) => `Auto-reconciles every ${minutes} min`,
      hrmConnectedBadge: "QSystem HRM connected",
      hrmFailedBadge: "HRM sync error"
    },
    approvals: {
      title: "Approvals",
      subtitle: "Important changes require confirmation by a second administrator before taking effect.",
      pendingTab: "Pending",
      decidedTab: "Completed",
      actionType: "Request type",
      requester: "Requested by",
      approver: "Reviewed by",
      operationId: "Request ID",
      payloadPreview: "Technical details",
      reasonLabel: "Note / Reason",
      reasonPlaceholder: "Enter an approval note or rejection reason",
      approveButton: "Approve",
      rejectButton: "Reject",
      sodDisabledHint: "You submitted this request, so another administrator must approve it.",
      approvedSuccess: "Request approved",
      rejectedSuccess: "Request rejected"
    },
    auditDlq: {
      title: "Activity & Sync",
      subtitle: "Track administrator actions and synchronization status across connected apps.",
      auditTab: "Activity log",
      outboxTab: "App sync status",
      operationIdLabel: "Request ID",
      correlationIdLabel: "Trace ID",
      operationIdPlaceholder: "Enter request ID",
      correlationIdPlaceholder: "Enter trace ID",
      searchButton: "Search",
      actor: "Performed by",
      action: "Action",
      target: "Target",
      outcome: "Outcome",
      timestamp: "Time",
      eventId: "Event ID",
      eventType: "Update type",
      attempts: "Attempts",
      deliveries: "App acknowledgements",
      retryButton: "Retry",
      retriedSuccess: "Queued for retry",
      statusFilter: "Status",
      allStatuses: "All"
    },
    governance: {
      title: "Software Entitlements, Delegation & Core HRM",
      subtitle:
        "Manage enterprise software/module/feature ceilings, automatic single-app to multi-app delegation, per-app admins, and employee access.",
      selectTenant: "Selected enterprise",
      modeNoApps: "No software entitled",
      modeSingleApp: "Single-App Owner Mode",
      modeSingleAppDesc:
        "This company has 1 active software package, so the Company Owner acts directly as the App Owner. Adding a 2nd software automatically switches to Multi-App Delegated Mode.",
      modeMultiApp: "Multi-App Delegated Mode",
      modeMultiAppDesc:
        "This company has 2+ active software packages. The Company Owner manages Core HRM and delegates or hands over App Admins per software.",
      ownerSectionTitle: "Company Owner Account",
      ownerNotAssigned: "No Company Owner account provisioned for this unit yet.",
      provisionOwnerButton: "Provision Company Owner",
      provisionOwnerTitle: "Provision Company Owner Account",
      entitlementsTitle: "Entitled Software, Modules & Features",
      entitlementsSubtitle:
        "Global Admin defines the entitlement ceiling. Company Owners and App Admins can only grant permissions within this ceiling.",
      configurePackageButton: "Configure package",
      configurePackageTitle: (productName) => `Configure entitlement: ${productName}`,
      delegateAdminsButton: "Assign App Admins",
      delegateAdminsTitle: (productName) => `Assign App Admins for ${productName}`,
      productEnabledLabel: "Enable this software for the enterprise",
      enabledBadge: "Entitled",
      disabledBadge: "Not entitled",
      implicitOwnerBadge: "Direct App Owner (1 app)",
      autoInheritedBadge: "Preserved from 1-app mode",
      noAppAdminYet: "No App Admin assigned yet",
      singleAppLockedHint: "Automatically unlocks when the company has 2+ software packages",
      coreHrmTitle: "Core HRM — Employee Directory & Access Grants",
      coreHrmSubtitle:
        "Company Owners add employees and manage per-app roles, modules, and features (auto-synced to QSystem and companion apps).",
      addEmployeeButton: "Add employee (Core HRM)",
      addEmployeeTitle: "Add new employee",
      manageGrantsButton: "Manage app access",
      manageGrantsTitle: (fullName) => `App access grants: ${fullName}`,
      appRoleLabel: "Role inside application",
      grantActiveLabel: "Allow employee to access this software",
      ceilingHint: "Only modules and features enabled by Global Admin for this enterprise are available.",
      savedSuccess: "Saved and dispatched sync events to connected software silos.",
      ownerProvisionedSuccess: "Company Owner provisioned successfully.",
      employeeCreatedSuccess: "Employee created in Core HRM and synced to Keycloak.",
      noEntitledAppsForGrant: "No software packages have been enabled by Global Admin yet."
    }
  }
};
