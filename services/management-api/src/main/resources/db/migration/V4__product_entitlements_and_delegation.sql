-- Enterprise Product Catalog, Tenant Entitlement Ceiling, Adaptive App Admin Delegation & Core HRM User Grants

ALTER TABLE admin_bindings
    ADD COLUMN is_company_owner BOOLEAN NOT NULL DEFAULT FALSE;

CREATE TABLE product_catalog (
    product_code VARCHAR(64) PRIMARY KEY,
    display_name VARCHAR(255) NOT NULL,
    description TEXT,
    modules_json TEXT NOT NULL,
    active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE TABLE tenant_entitlements (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenants(id),
    product_code VARCHAR(64) NOT NULL REFERENCES product_catalog(product_code),
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    enabled_modules_json TEXT NOT NULL,
    enabled_features_json TEXT NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    granted_by_sub VARCHAR(255),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uq_tenant_entitlements_tenant_product UNIQUE (tenant_id, product_code)
);

CREATE TABLE tenant_app_admins (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenants(id),
    product_code VARCHAR(64) NOT NULL REFERENCES product_catalog(product_code),
    identity_id UUID NOT NULL REFERENCES identity_records(id),
    active BOOLEAN NOT NULL DEFAULT TRUE,
    auto_inherited BOOLEAN NOT NULL DEFAULT FALSE,
    granted_by_sub VARCHAR(255),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uq_tenant_app_admins_tenant_product_identity UNIQUE (tenant_id, product_code, identity_id)
);

CREATE TABLE user_app_grants (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenants(id),
    identity_id UUID NOT NULL REFERENCES identity_records(id),
    product_code VARCHAR(64) NOT NULL REFERENCES product_catalog(product_code),
    app_role VARCHAR(64) NOT NULL DEFAULT 'EMPLOYEE',
    granted_modules_json TEXT NOT NULL,
    granted_features_json TEXT NOT NULL,
    active BOOLEAN NOT NULL DEFAULT TRUE,
    version BIGINT NOT NULL DEFAULT 0,
    updated_by_sub VARCHAR(255),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uq_user_app_grants_tenant_identity_product UNIQUE (tenant_id, identity_id, product_code)
);

CREATE INDEX idx_tenant_entitlements_tenant_enabled ON tenant_entitlements (tenant_id, enabled);
CREATE INDEX idx_tenant_app_admins_lookup ON tenant_app_admins (tenant_id, product_code, active);
CREATE INDEX idx_user_app_grants_tenant_product ON user_app_grants (tenant_id, product_code, active);
CREATE INDEX idx_user_app_grants_identity ON user_app_grants (identity_id, active);

-- Seed built-in Enterprise Software Catalog (QSystem + companion apps)
INSERT INTO product_catalog (product_code, display_name, description, modules_json, active, created_at, updated_at)
VALUES (
    'qsystem',
    'QSystem ERP',
    'Hệ thống Quản trị Doanh nghiệp hợp nhất (HRM, Công việc, CRM, Quy trình, Kho, Tài sản, Tài chính)',
    '[{"code":"qhrm","name":"QHRM — Nhân sự & Tổ chức","core":true,"features":[{"code":"qhrm.directory","name":"Danh bạ & Hồ sơ nhân sự lõi"},{"code":"qhrm.contracts","name":"Hợp đồng lao động"},{"code":"qhrm.attendance","name":"Chấm công & Ca làm"},{"code":"qhrm.leave","name":"Nghỉ phép & Duyệt phép"},{"code":"qhrm.payroll","name":"Bảng lương & Thuế"},{"code":"qhrm.recruitment","name":"Tuyển dụng & Onboarding"},{"code":"qhrm.performance","name":"Đánh giá & Đào tạo"}]},{"code":"qtask","name":"QTask — Công việc & Dự án","core":false,"features":[{"code":"qtask.tasks","name":"Quản lý công việc"},{"code":"qtask.projects","name":"Quản lý dự án"},{"code":"qtask.calendar","name":"Lịch biểu"},{"code":"qtask.files","name":"Tài liệu & Tệp đính kèm"}]},{"code":"qcrm","name":"QCRM — Khách hàng & Kinh doanh","core":false,"features":[{"code":"qcrm.contacts","name":"Danh bạ khách hàng"},{"code":"qcrm.pipeline","name":"Pipeline & Cơ hội"},{"code":"qcrm.deals","name":"Hợp đồng & Báo giá"}]},{"code":"qsocial","name":"QSocial — Truyền thông nội bộ","core":false,"features":[{"code":"qsocial.feed","name":"Bảng tin nội bộ"},{"code":"qsocial.groups","name":"Nhóm làm việc"},{"code":"qsocial.chat","name":"Nhắn tin nội bộ"}]},{"code":"qflow","name":"QFlow — Quy trình phê duyệt","core":false,"features":[{"code":"qflow.requests","name":"Tờ trình & Đề xuất"},{"code":"qflow.designer","name":"Thiết kế luồng duyệt"}]},{"code":"qsupply","name":"QSupply — Kho & Mua hàng","core":false,"features":[{"code":"qsupply.inventory","name":"Quản lý kho"},{"code":"qsupply.procurement","name":"Mua sắm & Nhà cung cấp"}]},{"code":"qasset","name":"QAsset — Tài sản doanh nghiệp","core":false,"features":[{"code":"qasset.registry","name":"Danh mục tài sản"},{"code":"qasset.maintenance","name":"Bảo trì & Cấp phát"}]},{"code":"qfinance","name":"QFinance — Tài chính nội bộ","core":false,"features":[{"code":"qfinance.expenses","name":"Thu chi & Hoàn ứng"},{"code":"qfinance.budgets","name":"Ngân sách"}]}]',
    TRUE,
    CURRENT_TIMESTAMP,
    CURRENT_TIMESTAMP
);

INSERT INTO product_catalog (product_code, display_name, description, modules_json, active, created_at, updated_at)
VALUES (
    'qpos',
    'QPOS — Bán hàng & Chuỗi cửa hàng',
    'Phần mềm bán hàng tại quầy, quản lý ca thu ngân và tồn kho cửa hàng',
    '[{"code":"pos_sales","name":"Bán hàng tại quầy","core":true,"features":[{"code":"pos_sales.checkout","name":"Tính tiền & Hóa đơn"},{"code":"pos_sales.shifts","name":"Đóng mở ca"},{"code":"pos_sales.refunds","name":"Đổi trả & Hoàn tiền"}]},{"code":"pos_inventory","name":"Tồn kho chi nhánh","core":false,"features":[{"code":"pos_inventory.stock","name":"Kiểm kê tồn kho"},{"code":"pos_inventory.transfers","name":"Điều chuyển chi nhánh"}]}]',
    TRUE,
    CURRENT_TIMESTAMP,
    CURRENT_TIMESTAMP
);

INSERT INTO product_catalog (product_code, display_name, description, modules_json, active, created_at, updated_at)
VALUES (
    'qaccounting',
    'QAccounting — Kế toán Doanh nghiệp',
    'Hệ thống sổ cái, hạch toán chứng từ, kê khai thuế và hóa đơn điện tử',
    '[{"code":"acc_ledger","name":"Sổ cái & Báo cáo tài chính","core":true,"features":[{"code":"acc_ledger.journals","name":"Bút toán & Chứng từ"},{"code":"acc_ledger.reports","name":"Báo cáo tài chính"}]},{"code":"acc_tax","name":"Thuế & Hóa đơn điện tử","core":false,"features":[{"code":"acc_tax.vat","name":"Kê khai GTGT"},{"code":"acc_tax.einvoice","name":"Phát hành hóa đơn điện tử"}]}]',
    TRUE,
    CURRENT_TIMESTAMP,
    CURRENT_TIMESTAMP
);

INSERT INTO product_catalog (product_code, display_name, description, modules_json, active, created_at, updated_at)
VALUES (
    'demo-crm',
    'Enterprise CRM Standalone',
    'Ứng dụng CRM độc lập kết nối chuẩn OIDC Enterprise SSO',
    '[{"code":"crm_core","name":"CRM Cốt lõi","core":true,"features":[{"code":"crm_core.leads","name":"Quản lý Leads"},{"code":"crm_core.accounts","name":"Khách hàng doanh nghiệp"},{"code":"crm_core.reports","name":"Báo cáo doanh số"}]}]',
    TRUE,
    CURRENT_TIMESTAMP,
    CURRENT_TIMESTAMP
);
