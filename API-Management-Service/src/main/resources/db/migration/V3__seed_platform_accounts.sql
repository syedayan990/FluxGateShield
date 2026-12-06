INSERT INTO management_users
(organization_id,
 roles_id,
 username,
 password_hash,
 enable,
 created_at,
 updated_at)
SELECT NULL,
       roles.id,
       'Syed-Ayan',
       '$2y$10$PpskG.tM5XOzOfB3pHCrcOLv6gzsvEQP0xf98uAu7lZgKYD7BmGWi',
       TRUE,
       CURRENT_TIMESTAMP(6),
       CURRENT_TIMESTAMP(6)
FROM roles
WHERE roles.name = 'PLATFORM_ADMIN';


INSERT INTO management_users
(organization_id,
 roles_id,
 username,
 password_hash,
 enable,
 created_at,
 updated_at)
SELECT NULL,
       roles.id,
       'gateway-service',
       '$2y$10$K1dULj.ktBTSFV1ripxbNupczJ2VzzLGwvzW42MU3qUmGucHXM7d2',
       TRUE,
       CURRENT_TIMESTAMP(6),
       CURRENT_TIMESTAMP(6)
FROM roles
WHERE roles.name = 'GATEWAY_SERVICE';