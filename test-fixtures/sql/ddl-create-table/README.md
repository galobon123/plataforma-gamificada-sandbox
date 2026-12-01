# Create the project table

The table `department` already exists. Create a table `project` with:

- `id`: whole number, identity starting at 1 and incrementing by 1, primary key.
- `name`: text of up to 100 characters (`NVARCHAR(100)`), required.
- `budget`: decimal number with 12 digits and 2 decimals, 0 by default.
- `start_date`: a date, optional.
- `department_id`: a whole number that references `department(id)`.
