-- 容器首次初始化辅助脚本（仅空数据卷首启执行）。
-- 官方 mysql 镜像在设置 MYSQL_DATABASE 时会把它作为初始化会话默认库；
-- 本文件显式建库/切库，保证手动按文件名执行时也落在 rdmpdb。
CREATE DATABASE IF NOT EXISTS `rdmpdb`
  DEFAULT CHARACTER SET utf8mb4
  DEFAULT COLLATE utf8mb4_unicode_ci;

USE `rdmpdb`;
