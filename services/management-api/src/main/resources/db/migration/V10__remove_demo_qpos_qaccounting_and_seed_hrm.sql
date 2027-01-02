-- Remove non-production demo catalog products (qpos, qaccounting) and ensure official QHRM (`hrm`) catalog entry exists.
DELETE FROM access_requests WHERE product_code IN ('qpos', 'qaccounting');
DELETE FROM user_app_grants WHERE product_code IN ('qpos', 'qaccounting');
DELETE FROM tenant_app_admins WHERE product_code IN ('qpos', 'qaccounting');
DELETE FROM tenant_entitlements WHERE product_code IN ('qpos', 'qaccounting');
DELETE FROM product_catalog WHERE product_code IN ('qpos', 'qaccounting');

INSERT INTO product_catalog (product_code, display_name, description, modules_json, active, created_at, updated_at)
SELECT
    'hrm',
    'QHRM — Nhân sự & Tiền lương',
    'Hệ thống Quản trị Nhân sự, Chấm công, Nghỉ phép và Tiền lương chuẩn Doanh nghiệp Việt Nam',
    '[{"code":"CORE_HR","name":"Hồ sơ nhân sự & Hợp đồng","core":true,"features":[{"code":"qhrm.directory","name":"Danh bạ & Hồ sơ 360°"},{"code":"qhrm.contracts","name":"Hợp đồng & Kho tài liệu mã hóa"}]},{"code":"ATTENDANCE_LEAVE","name":"Chấm công & Nghỉ phép","core":true,"features":[{"code":"qhrm.attendance","name":"Chấm công & Ca làm việc"},{"code":"qhrm.leave","name":"Nghỉ phép & Duyệt đơn"}]},{"code":"PAYROLL","name":"Tiền lương & Thuế TNCN","core":false,"features":[{"code":"qhrm.payroll","name":"Bảng lương, BHXH & Phiếu lương PDF"}]},{"code":"MULTI_ENTITY","name":"Đa pháp nhân","core":false,"features":[{"code":"qhrm.multi_entity","name":"Quản trị nhiều công ty thành viên"}]}]',
    TRUE,
    CURRENT_TIMESTAMP,
    CURRENT_TIMESTAMP
WHERE NOT EXISTS (
    SELECT 1 FROM product_catalog WHERE product_code = 'hrm'
);
