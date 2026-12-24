-- 任务库。字符集与正式库一致（MySQL 9.7 的 utf8mb4_0900_ai_ci）。故意不写 IF NOT EXISTS：库已在就停下来看是谁建的。
CREATE DATABASE n_job DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
