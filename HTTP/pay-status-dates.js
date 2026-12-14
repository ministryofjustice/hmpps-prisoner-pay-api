const date = new Date();
date.setDate(date.getDate() + 1);
const formatDate = date => `${date.getFullYear()}-${String(date.getMonth() + 1).padStart(2, "0")}-${String(date.getDate()).padStart(2, "0")}`;
request.variables.set("startDate", formatDate(date));
date.setDate(date.getDate() + 42);
request.variables.set("endDate", formatDate(date));
